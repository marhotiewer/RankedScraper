package io.github.marhotiewer;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.FileNotFoundException;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Polite JSON GETs for the ScoreSaber and BeatLeader APIs, shared by {@link RankedSongScraper} and
 * {@link PlayerApi}: a per-site {@link RateLimiter}, a hard deadline per request (body included),
 * retries with backoff for network and server errors, and pausing a whole site when it answers
 * "too many requests". HTTP 404 throws {@link FileNotFoundException}; other 4xx fail at once.
 */
final class JsonHttp {

    static final int MAX_ATTEMPTS = 5;              // for network errors and server errors
    static final int MAX_RATE_LIMITED = 10;         // "too many requests" answers per request
    static final Duration REQUEST_DEADLINE = Duration.ofSeconds(30); // whole request, body included
    static final Duration MAX_RATE_LIMIT_WAIT = Duration.ofSeconds(90);

    /** How RankedScraper introduces itself to ScoreSaber, BeatLeader and BeatSaver. */
    static final String USER_AGENT = AppPaths.USER_AGENT;

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private JsonHttp() {
    }

    /** A fresh client: HTTP/1.1 spreads parallel requests over separate connections. */
    static HttpClient newClient() {
        return HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(Duration.ofSeconds(10))
                .followRedirects(HttpClient.Redirect.NORMAL)
                .build();
    }

    /**
     * GET + parse JSON. Network errors, timeouts and 5xx are retried with backoff; "too many
     * requests" (429) pauses the whole platform for as long as the server asks. Other 4xx fail at once.
     */
    static JsonNode get(HttpClient client, String url, RateLimiter limiter)
            throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                .timeout(REQUEST_DEADLINE) // only covers the response headers; see send()
                .header("Accept", "application/json")
                .header("User-Agent", USER_AGENT)
                .GET()
                .build();

        IOException lastError = null;
        int failures = 0;
        int rateLimited = 0;
        while (true) {
            limiter.acquire();
            HttpResponse<String> response = null;
            try {
                response = send(client, request);
            } catch (IOException e) {
                lastError = e; // timeouts, resets, TLS hiccups: all worth retrying
            }

            if (response != null && response.statusCode() == 200) {
                return MAPPER.readTree(response.body());
            }

            if (response != null && response.statusCode() == 429) {
                lastError = new IOException("HTTP 429 (too many requests) from " + url);
                if (++rateLimited > MAX_RATE_LIMITED) break;
                limiter.pause(rateLimitWait(response)); // every request to this platform waits
                continue;
            }

            if (response != null && response.statusCode() == 404) {
                throw new FileNotFoundException("Not found (HTTP 404): " + url);
            }
            if (response != null && response.statusCode() < 500) {
                throw new IOException("HTTP " + response.statusCode() + " from " + url); // 4xx: retrying won't help
            }
            if (response != null) lastError = new IOException("HTTP " + response.statusCode() + " from " + url);
            if (++failures >= MAX_ATTEMPTS) break;
            Thread.sleep(1000L << (failures - 1)); // 1s, 2s, 4s, 8s
        }
        throw new IOException("Giving up after repeated failures: " + url, lastError);
    }

    /**
     * Sends the request with a deadline for the whole response, body included. The client's own
     * timeout stops at the headers, so a connection that stalls mid-body would otherwise block forever.
     */
    private static HttpResponse<String> send(HttpClient client, HttpRequest request)
            throws IOException, InterruptedException {
        CompletableFuture<HttpResponse<String>> future = client.sendAsync(request, HttpResponse.BodyHandlers.ofString());
        try {
            return future.get(REQUEST_DEADLINE.toMillis(), TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            future.cancel(true);
            throw new HttpTimeoutException("No complete response within " + REQUEST_DEADLINE.toSeconds() + " s");
        } catch (InterruptedException e) {
            future.cancel(true);
            throw e;
        } catch (ExecutionException e) {
            if (e.getCause() instanceof IOException io) throw io;
            throw new IOException(e.getCause());
        }
    }

    /** How long a 429 asks us to wait: Retry-After, else the rate-limit reset header, else 5 s. Capped. */
    private static Duration rateLimitWait(HttpResponse<?> response) {
        Duration wait = header(response, "Retry-After")
                .or(() -> header(response, "X-RateLimit-Reset"))
                .map(JsonHttp::parseWait)
                .orElse(Duration.ofSeconds(5));
        return wait.compareTo(MAX_RATE_LIMIT_WAIT) > 0 ? MAX_RATE_LIMIT_WAIT : wait;
    }

    private static Optional<String> header(HttpResponse<?> response, String name) {
        return response.headers().firstValue(name);
    }

    /** Seconds to wait, or a Unix timestamp (seconds) to wait until. Unparseable: 5 s. */
    private static Duration parseWait(String value) {
        try {
            long n = Long.parseLong(value.trim());
            long now = System.currentTimeMillis() / 1000;
            long seconds = n > 1_000_000_000L ? n - now : n; // large values are timestamps
            return Duration.ofSeconds(Math.max(1, seconds));
        } catch (NumberFormatException e) {
            return Duration.ofSeconds(5); // e.g. an HTTP date; use a sane default
        }
    }

    /**
     * Spaces requests to one platform evenly, shared by all threads. After a "too many
     * requests" answer, it pauses every request for the requested time and halves the rate
     * (down to one request per second), so the scrape settles below the server's limit.
     */
    static final class RateLimiter {
        private static final long MAX_INTERVAL_NANOS = 1_000_000_000L;

        private long intervalNanos;
        private long next = System.nanoTime();
        private long pausedUntil = System.nanoTime();

        RateLimiter(int perSecond) {
            this.intervalNanos = 1_000_000_000L / perSecond;
        }

        void acquire() throws InterruptedException {
            while (true) {
                long waitNanos;
                synchronized (this) {
                    long now = System.nanoTime();
                    long slot = Math.max(now, Math.max(next, pausedUntil));
                    if (slot <= now) {
                        next = now + intervalNanos;
                        return;
                    }
                    waitNanos = slot - now;
                }
                Thread.sleep(Duration.ofNanos(waitNanos)); // then check again: a pause may have started meanwhile
            }
        }

        synchronized void pause(Duration duration) {
            pausedUntil = Math.max(pausedUntil, System.nanoTime() + duration.toNanos());
            intervalNanos = Math.min(MAX_INTERVAL_NANOS, intervalNanos * 2);
        }

        synchronized long pausedNanosLeft() {
            return Math.max(0, pausedUntil - System.nanoTime());
        }
    }
}
