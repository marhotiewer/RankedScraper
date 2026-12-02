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
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Scrapes the ranked leaderboards of ScoreSaber and BeatLeader and merges them
 * into one entry per song (keyed by lowercase hash, not per difficulty).
 *
 * Progress reporting is optional: pass a {@link ProgressListener} or null.
 * Progress is reported per platform and restarts from 0 for each one.
 * To cancel, interrupt the thread running scrape(); it then throws InterruptedException.
 *
 * Requires Java 17+ and Jackson (com.fasterxml.jackson.core:jackson-databind).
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
     * Receives progress updates. Only {@link #onPageCompleted} must be implemented,
     * so a lambda works: {@code scraper.scrape((p, done, total) -> ...)}.
     *
     * Callbacks run on the thread that called scrape(). In a GUI, run scrape() on a
     * background thread and hop to the UI thread inside the callbacks
     * (SwingUtilities.invokeLater, Platform.runLater, ...).
     */
    @FunctionalInterface
    public interface ProgressListener {

        /** A platform is about to be processed. Reset your progress bar to 0 here. */
        default void onPlatformStart(Platform platform) { }

        /**
         * A page finished processing.
         *
         * @param pagesCompleted pages done so far for this platform (1-based)
         * @param totalPages     total pages for this platform, as reported by its API
         */
        void onPageCompleted(Platform platform, int pagesCompleted, int totalPages);

        /** All pages of this platform are done. */
        default void onPlatformFinished(Platform platform) { }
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

    private static final String SCORESABER_URL =
            "https://scoresaber.com/api/v2/leaderboards?status=RANKED&page=%d&limit=%d";
    private static final String BEATLEADER_URL =
            "https://api.beatleader.xyz/leaderboards?type=ranked&page=%d&count=%d";

    private static final int PAGE_SIZE = 50;
    private static final int MAX_PAGES = 1000;          // safety cap against endless loops
    private static final int MAX_ATTEMPTS = 5;
    private static final long REQUEST_DELAY_MS = 300;   // be polite to the APIs

    private final HttpClient client = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build();
    private final ObjectMapper mapper = new ObjectMapper();

    /**
     * Fetches both platforms and returns one entry per song, sorted by name.
     * Throws if either platform fails.
     *
     * @param listener optional progress listener, may be null
     */
    public List<RankedSong> scrape(ProgressListener listener) throws IOException, InterruptedException {
        ProgressListener progress = listener != null ? listener : (p, done, total) -> { };

        Map<String, SongBuilder> songs = new LinkedHashMap<>();
        scrapeScoreSaber(songs, progress);
        scrapeBeatLeader(songs, progress);

        List<RankedSong> result = new ArrayList<>(songs.size());
        for (SongBuilder song : songs.values()) result.add(song.build());
        result.sort(Comparator.comparing(s -> s.name().toLowerCase(Locale.ROOT)));
        return result;
    }

    // ---------------------------------------------------------------- ScoreSaber

    private void scrapeScoreSaber(Map<String, SongBuilder> songs, ProgressListener progress)
            throws IOException, InterruptedException {
        Platform platform = Platform.SCORESABER;
        notifyStart(progress, platform);

        int page = 1;
        while (page <= MAX_PAGES) {
            JsonNode root = fetchJson(String.format(SCORESABER_URL, page, PAGE_SIZE));
            JsonNode data = root.path("data");
            if (!data.isArray() || data.isEmpty()) break;

            for (JsonNode entry : data) {
                JsonNode map = entry.path("map");
                merge(songs, platform,
                        text(map, "hash"),
                        text(map, "songName"),
                        text(map, "songAuthorName"),
                        text(map, "levelAuthorName"));
            }

            int totalPages = Math.max(page, root.path("metadata").path("totalPages").asInt(page));
            notifyPage(progress, platform, page, totalPages);

            if (page >= totalPages) break;
            page++;
            Thread.sleep(REQUEST_DELAY_MS);
        }

        notifyFinished(progress, platform);
    }

    // ---------------------------------------------------------------- BeatLeader

    private void scrapeBeatLeader(Map<String, SongBuilder> songs, ProgressListener progress)
            throws IOException, InterruptedException {
        Platform platform = Platform.BEATLEADER;
        notifyStart(progress, platform);

        int page = 1;
        while (page <= MAX_PAGES) {
            JsonNode root = fetchJson(String.format(BEATLEADER_URL, page, PAGE_SIZE));
            JsonNode data = root.path("data");
            if (!data.isArray() || data.isEmpty()) break;

            for (JsonNode entry : data) {
                JsonNode song = entry.path("song");
                merge(songs, platform,
                        text(song, "hash"),
                        text(song, "name"),
                        text(song, "author"),
                        text(song, "mapper"));
            }

            long total = root.path("metadata").path("total").asLong(0);
            int totalPages = total > 0
                    ? (int) Math.max(page, (total + PAGE_SIZE - 1) / PAGE_SIZE)
                    : page; // total unknown: best guess is "this was the last page so far"
            notifyPage(progress, platform, page, totalPages);

            if (total > 0 && (long) page * PAGE_SIZE >= total) break;
            if (total == 0 && data.size() < PAGE_SIZE) break;
            page++;
            Thread.sleep(REQUEST_DELAY_MS);
        }

        notifyFinished(progress, platform);
    }

    // ---------------------------------------------------------------- listener helpers

    // A misbehaving listener (e.g. a GUI exception) must never break the scrape.

    private static void notifyStart(ProgressListener l, Platform p) {
        try { l.onPlatformStart(p); } catch (RuntimeException ignored) { }
    }

    private static void notifyPage(ProgressListener l, Platform p, int done, int total) {
        try { l.onPageCompleted(p, done, total); } catch (RuntimeException ignored) { }
    }

    private static void notifyFinished(ProgressListener l, Platform p) {
        try { l.onPlatformFinished(p); } catch (RuntimeException ignored) { }
    }

    // ---------------------------------------------------------------- helpers

    /** Adds or updates the song; fills in blank fields from whichever platform has them. */
    private static void merge(Map<String, SongBuilder> songs, Platform platform,
                              String hash, String name, String artist, String mapper) {
        if (hash.isEmpty()) return;
        String key = hash.toLowerCase(Locale.ROOT);

        SongBuilder song = songs.computeIfAbsent(key, SongBuilder::new);
        song.rankedOn.add(platform);
        if (song.name.isEmpty()) song.name = name;
        if (song.artist.isEmpty()) song.artist = artist;
        if (song.mapper.isEmpty()) song.mapper = mapper;
    }

    /** Null-safe, trimmed text value ("" if missing or null). */
    private static String text(JsonNode node, String field) {
        JsonNode value = node.path(field);
        if (value.isMissingNode() || value.isNull()) return "";
        return value.asText("").trim();
    }

    /** GET + parse JSON, with retries on network errors, 429 and 5xx responses. A 404 or other 4xx fails at once. */
    private JsonNode fetchJson(String url) throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofSeconds(30))
                .header("Accept", "application/json")
                .header("User-Agent", "RankedSongScraper/1.0")
                .GET()
                .build();

        IOException lastError = null;
        for (int attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
            long backoffMs = 1000L * (1L << (attempt - 1)); // 1s, 2s, 4s, 8s, 16s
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
}