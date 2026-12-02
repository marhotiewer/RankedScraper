package io.github.marhotiewer;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorCompletionService;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/**
 * Scrapes the ranked leaderboards of ScoreSaber and BeatLeader and merges them
 * into one entry per song (keyed by lowercase hash, not per difficulty).
 *
 * Both platforms are fetched at the same time, several pages at once, while each
 * platform is limited to {@value #REQUESTS_PER_SECOND} requests per second to stay polite.
 *
 * Progress reporting is optional: pass a {@link ProgressListener} or null.
 * To cancel, interrupt the thread running scrape(); it then throws InterruptedException.
 *
 * Requires Java 21+ and Jackson (com.fasterxml.jackson.core:jackson-databind).
 */
public class RankedSongScraper {

    public enum Platform {
        SCORESABER("ScoreSaber"),
        BEATLEADER("BeatLeader");

        private final String displayName;

        Platform(String displayName) {
            this.displayName = displayName;
        }

        public String getDisplayName() {
            return displayName;
        }
    }

    /**
     * Receives progress as pages are fetched, counted over both platforms together.
     *
     * Callbacks run on the thread that called scrape(). In a GUI, run scrape() on a
     * background thread and hop to the UI thread inside the callback
     * (SwingUtilities.invokeLater, Platform.runLater, ...).
     */
    @FunctionalInterface
    public interface ProgressListener {
        /** @param totalPages all pages of both platforms; known from the first progress call on */
        void onProgress(int pagesDone, int totalPages);
    }

    /**
     * One song, regardless of how many difficulties are ranked.
     *
     * @param hash     lowercase level hash
     * @param rankedOn the platforms this song is ranked on (never empty, unmodifiable)
     */
    public record RankedSong(String hash, String name, String artist, String mapper, Set<Platform> rankedOn) {
        public boolean isRankedOn(Platform platform) { return rankedOn.contains(platform); }
        public boolean isRankedOnBoth() { return rankedOn.size() == Platform.values().length; }
    }

    private static final String SCORESABER_URL =
            "https://scoresaber.com/api/v2/leaderboards?status=RANKED&page=%d&limit=%d";
    private static final String BEATLEADER_URL =
            "https://api.beatleader.xyz/leaderboards?type=ranked&page=%d&count=%d";

    private static final int PAGE_SIZE = 50;
    private static final int MAX_PAGES = 1000;            // safety cap against endless loops
    private static final int MAX_ATTEMPTS = 5;
    private static final int REQUESTS_PER_SECOND = 5;     // per platform: be polite to the APIs

    /** One song as listed by a platform, before merging. */
    private record Entry(String hash, String name, String artist, String mapper) { }

    /** One fetched page. totalPages is 0 if the API did not say. */
    private record Page(Platform platform, int number, List<Entry> entries, int totalPages) { }

    private final HttpClient client = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build();
    private final ObjectMapper mapper = new ObjectMapper();

    /**
     * Fetches both platforms and returns one entry per song, sorted by name.
     * Throws if any page fails (after retries).
     *
     * @param listener optional progress listener, may be null
     */
    public List<RankedSong> scrape(ProgressListener listener) throws IOException, InterruptedException {
        ProgressListener progress = listener != null ? listener : (done, total) -> { };
        Map<Platform, RateLimiter> limiters = new EnumMap<>(Platform.class);
        for (Platform p : Platform.values()) limiters.put(p, new RateLimiter(REQUESTS_PER_SECOND));

        Map<Platform, List<Page>> pages = new EnumMap<>(Platform.class);
        ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor(); // the rate limiters pace the requests
        try {
            ExecutorCompletionService<Page> fetches = new ExecutorCompletionService<>(pool);

            // 1) the first page of each platform tells how many pages there are
            for (Platform p : Platform.values()) fetches.submit(() -> fetchPage(p, 1, limiters.get(p)));
            List<Page> firstPages = new ArrayList<>();
            int total = 0;
            while (firstPages.size() < Platform.values().length) {
                Page page = take(fetches);
                firstPages.add(page);
                total += Math.max(1, page.totalPages());
            }
            int done = firstPages.size();
            int pending = 0;
            notifyProgress(progress, done, total);

            // 2) all remaining pages, both platforms at the same time
            for (Page first : firstPages) {
                pages.put(first.platform(), new ArrayList<>(List.of(first)));
                if (first.entries().isEmpty()) continue;
                if (first.totalPages() == 0) {
                    // the API did not report a page count: fall back to page by page (rare)
                    fetchSequentially(first, pages.get(first.platform()), limiters.get(first.platform()));
                    continue;
                }
                int last = Math.min(first.totalPages(), MAX_PAGES);
                for (int n = 2; n <= last; n++) {
                    int number = n;
                    Platform p = first.platform();
                    fetches.submit(() -> fetchPage(p, number, limiters.get(p)));
                    pending++;
                }
            }
            while (pending > 0) {
                Page page = take(fetches);
                pending--;
                pages.get(page.platform()).add(page);
                notifyProgress(progress, ++done, total);
            }
        } finally {
            pool.shutdownNow(); // on failure or cancel: stop the requests still running
        }

        // merge in a fixed order (platform, then page), so the result never depends on timing
        Map<String, SongBuilder> songs = new LinkedHashMap<>();
        for (Platform p : Platform.values()) {
            List<Page> list = new ArrayList<>(pages.getOrDefault(p, List.of()));
            list.sort(Comparator.comparingInt(Page::number));
            for (Page page : list) {
                for (Entry e : page.entries()) merge(songs, p, e);
            }
        }

        List<RankedSong> result = new ArrayList<>(songs.size());
        for (SongBuilder song : songs.values()) result.add(song.build());
        result.sort(Comparator.comparing(s -> s.name().toLowerCase(Locale.ROOT)));
        return result;
    }

    /** Fallback when the page count is unknown: keep fetching until a short or empty page. */
    private void fetchSequentially(Page first, List<Page> into, RateLimiter limiter)
            throws IOException, InterruptedException {
        Page page = first;
        while (page.entries().size() >= PAGE_SIZE && page.number() < MAX_PAGES) {
            page = fetchPage(first.platform(), page.number() + 1, limiter);
            if (page.entries().isEmpty()) break;
            into.add(page);
        }
    }

    // ---------------------------------------------------------------- platforms

    private Page fetchPage(Platform platform, int number, RateLimiter limiter)
            throws IOException, InterruptedException {
        return switch (platform) {
            case SCORESABER -> {
                JsonNode root = fetchJson(String.format(SCORESABER_URL, number, PAGE_SIZE), limiter);
                List<Entry> entries = new ArrayList<>();
                for (JsonNode item : root.path("data")) {
                    JsonNode map = item.path("map");
                    entries.add(new Entry(text(map, "hash"), text(map, "songName"),
                            text(map, "songAuthorName"), text(map, "levelAuthorName")));
                }
                int totalPages = root.path("metadata").path("totalPages").asInt(0);
                yield new Page(platform, number, entries, totalPages);
            }
            case BEATLEADER -> {
                JsonNode root = fetchJson(String.format(BEATLEADER_URL, number, PAGE_SIZE), limiter);
                List<Entry> entries = new ArrayList<>();
                for (JsonNode item : root.path("data")) {
                    JsonNode song = item.path("song");
                    entries.add(new Entry(text(song, "hash"), text(song, "name"),
                            text(song, "author"), text(song, "mapper")));
                }
                long total = root.path("metadata").path("total").asLong(0);
                int totalPages = total > 0 ? (int) Math.min(MAX_PAGES, (total + PAGE_SIZE - 1) / PAGE_SIZE) : 0;
                yield new Page(platform, number, entries, totalPages);
            }
        };
    }

    // ---------------------------------------------------------------- merging

    /** Mutable form of {@link RankedSong} used while merging both platforms. */
    private static final class SongBuilder {
        private final String hash;
        private String name = "";
        private String artist = "";
        private String mapper = "";
        private final Set<Platform> rankedOn = EnumSet.noneOf(Platform.class);

        private SongBuilder(String hash) {
            this.hash = hash;
        }

        private RankedSong build() {
            return new RankedSong(hash, name, artist, mapper, Collections.unmodifiableSet(EnumSet.copyOf(rankedOn)));
        }
    }

    /** Adds or updates the song; fills in blank fields from whichever platform has them. */
    private static void merge(Map<String, SongBuilder> songs, Platform platform, Entry e) {
        if (e.hash().isEmpty()) return;
        SongBuilder song = songs.computeIfAbsent(e.hash().toLowerCase(Locale.ROOT), SongBuilder::new);
        song.rankedOn.add(platform);
        if (song.name.isEmpty()) song.name = e.name();
        if (song.artist.isEmpty()) song.artist = e.artist();
        if (song.mapper.isEmpty()) song.mapper = e.mapper();
    }

    // ---------------------------------------------------------------- helpers

    /** Waits for the next finished page, unwrapping its exception if it failed. */
    private static Page take(ExecutorCompletionService<Page> fetches) throws IOException, InterruptedException {
        Future<Page> future = fetches.take();
        try {
            return future.get();
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            if (cause instanceof IOException io) throw io;
            if (cause instanceof InterruptedException ie) throw ie;
            if (cause instanceof RuntimeException re) throw re;
            throw new IOException(cause);
        }
    }

    // A misbehaving listener (e.g. a GUI exception) must never break the scrape.
    private static void notifyProgress(ProgressListener l, int done, int total) {
        try { l.onProgress(done, total); } catch (RuntimeException ignored) { }
    }

    /** Null-safe, trimmed text value ("" if missing or null). */
    private static String text(JsonNode node, String field) {
        JsonNode value = node.path(field);
        if (value.isMissingNode() || value.isNull()) return "";
        return value.asText("").trim();
    }

    /** GET + parse JSON, with retries on network errors, 429 and 5xx responses. A 404 or other 4xx fails at once. */
    private JsonNode fetchJson(String url, RateLimiter limiter) throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofSeconds(30))
                .header("Accept", "application/json")
                .header("User-Agent", "RankedSongScraper/1.0")
                .GET()
                .build();

        IOException lastError = null;
        for (int attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
            long backoffMs = 1000L * (1L << (attempt - 1)); // 1s, 2s, 4s, 8s, 16s

            limiter.acquire();
            HttpResponse<String> response = null;
            try {
                response = client.send(request, HttpResponse.BodyHandlers.ofString());
            } catch (IOException e) {
                lastError = e; // timeouts, resets, TLS hiccups: all worth retrying
            }

            if (response != null) {
                int status = response.statusCode();

                if (status == 200) {
                    return mapper.readTree(response.body());
                }
                if (status == 429 || status >= 500) {
                    lastError = new IOException("HTTP " + status + " from " + url);
                    backoffMs = response.headers().firstValue("Retry-After")
                            .map(RankedSongScraper::parseRetryAfterMs)
                            .orElse(backoffMs);
                } else {
                    throw new IOException("HTTP " + status + " from " + url); // other 4xx: retrying won't help
                }
            }
            if (attempt < MAX_ATTEMPTS) Thread.sleep(backoffMs);
        }
        throw new IOException("Giving up after " + MAX_ATTEMPTS + " attempts: " + url, lastError);
    }

    private static long parseRetryAfterMs(String value) {
        try {
            return Math.max(1, Long.parseLong(value.trim())) * 1000L;
        } catch (NumberFormatException e) {
            return 5000L; // header was an HTTP date or garbage; use a sane default
        }
    }

    /** Spaces requests evenly: at most the given number per second, shared by all threads. */
    private static final class RateLimiter {
        private final long intervalNanos;
        private long next = System.nanoTime();

        RateLimiter(int perSecond) {
            this.intervalNanos = 1_000_000_000L / perSecond;
        }

        void acquire() throws InterruptedException {
            long waitNanos;
            synchronized (this) {
                long now = System.nanoTime();
                long slot = Math.max(now, next);
                next = slot + intervalNanos;
                waitNanos = slot - now;
            }
            if (waitNanos > 0) Thread.sleep(Duration.ofNanos(waitNanos));
        }
    }
}
