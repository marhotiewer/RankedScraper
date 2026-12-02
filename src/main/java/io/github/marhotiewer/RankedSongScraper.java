package io.github.marhotiewer;

import com.fasterxml.jackson.databind.JsonNode;

import java.io.IOException;
import java.net.http.HttpClient;
import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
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
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Scrapes the ranked leaderboards of ScoreSaber and BeatLeader and merges them into one
 * {@link RankedSong} per map (keyed by lowercase hash), keeping every ranked difficulty with its
 * star rating, plus the BeatSaver key, cover, BPM, length and ranked date where the platforms give them.
 *
 * Both platforms are fetched at the same time, several pages at once, while each
 * platform is limited to {@value #REQUESTS_PER_SECOND} requests per second to stay polite.
 * When a platform answers "too many requests", that whole platform pauses for as long
 * as it asks and then continues more slowly. Every request has a hard deadline, so a
 * stalled connection is retried instead of hanging the scrape.
 *
 * Progress reporting is optional: pass a {@link ProgressListener} or null.
 * To cancel, interrupt the thread running scrape(); it then throws InterruptedException.
 *
 * Requires Java 21+ and Jackson (com.fasterxml.jackson.core:jackson-databind); uses
 * {@link Platform}, {@link RankedSong} and {@link RankedDifficulty}.
 */
public class RankedSongScraper {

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

        /**
         * A platform asked to slow down and is paused; called about twice a second while
         * waiting, so a countdown can be shown. Progress continues by itself afterwards.
         */
        default void onRateLimited(Platform platform, int secondsLeft) { }
    }

    private static final String SCORESABER_URL =
            "https://scoresaber.com/api/v2/leaderboards?status=RANKED&page=%d&limit=%d";
    private static final String BEATLEADER_URL =
            "https://api.beatleader.xyz/leaderboards?type=ranked&page=%d&count=%d";

    private static final int PAGE_SIZE = 50;
    private static final int MAX_PAGES = 1000;              // safety cap against endless loops
    private static final int REQUESTS_PER_SECOND = 5;       // per platform: be polite to the APIs

    /** One ranked difficulty as listed by a platform, before merging. */
    record Entry(String hash, String name, String subName, String artist, String mapper, String key,
                 String coverUrl, double bpm, int duration, RankedDifficulty difficulty) { }

    /** One fetched page. totalPages is 0 if the API did not say. */
    record Page(Platform platform, int number, List<Entry> entries, int totalPages) { }

    /** Everything one scrape() call uses; nothing is shared between calls. */
    private record Session(HttpClient client, Map<Platform, JsonHttp.RateLimiter> limiters) { }

    /**
     * Fetches both platforms and returns one entry per song, sorted by name.
     * Throws if any page fails (after retries).
     *
     * @param listener optional progress listener, may be null
     */
    public List<RankedSong> scrape(ProgressListener listener) throws IOException, InterruptedException {
        ProgressListener progress = listener != null ? listener : (done, total) -> { };
        Map<Platform, JsonHttp.RateLimiter> limiters = new EnumMap<>(Platform.class);
        for (Platform p : Platform.values()) limiters.put(p, new JsonHttp.RateLimiter(REQUESTS_PER_SECOND));

        // A fresh client per scrape: no connection from an earlier run can affect this one.
        // HTTP/1.1 spreads parallel requests over separate connections, so one stalled
        // connection cannot hold up every page (as it can when HTTP/2 multiplexes them all).
        HttpClient client = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(Duration.ofSeconds(10))
                .followRedirects(HttpClient.Redirect.NORMAL)
                .build();
        Session session = new Session(client, limiters);

        Map<Platform, List<Page>> pages = new EnumMap<>(Platform.class);
        ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor(); // the rate limiters pace the requests
        try {
            ExecutorCompletionService<Page> fetches = new ExecutorCompletionService<>(pool);

            // 1) the first page of each platform tells how many pages there are
            for (Platform p : Platform.values()) fetches.submit(() -> fetchPage(session, p, 1));
            List<Page> firstPages = new ArrayList<>();
            int total = 0;
            while (firstPages.size() < Platform.values().length) {
                Page page = next(fetches, limiters, progress);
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
                    fetchSequentially(session, first, pages.get(first.platform()));
                    continue;
                }
                int last = Math.min(first.totalPages(), MAX_PAGES);
                for (int n = 2; n <= last; n++) {
                    int number = n;
                    Platform p = first.platform();
                    fetches.submit(() -> fetchPage(session, p, number));
                    pending++;
                }
            }
            while (pending > 0) {
                Page page = next(fetches, limiters, progress);
                pending--;
                pages.get(page.platform()).add(page);
                notifyProgress(progress, ++done, total);
            }
        } finally {
            pool.shutdownNow();   // on failure or cancel: stop the requests still running
            client.shutdownNow(); // release this scrape's connections and threads
        }

        // merge in a fixed order (platform, then page), so the result never depends on timing.
        // ScoreSaber comes first, so its key and cover win when both platforms have one.
        List<Entry> entries = new ArrayList<>();
        for (Platform p : Platform.values()) {
            List<Page> list = new ArrayList<>(pages.getOrDefault(p, List.of()));
            list.sort(Comparator.comparingInt(Page::number));
            for (Page page : list) entries.addAll(page.entries());
        }
        return merge(entries);
    }

    /** Fallback when the page count is unknown: keep fetching until a short or empty page. */
    private void fetchSequentially(Session session, Page first, List<Page> into)
            throws IOException, InterruptedException {
        Page page = first;
        while (page.entries().size() >= PAGE_SIZE && page.number() < MAX_PAGES) {
            page = fetchPage(session, first.platform(), page.number() + 1);
            if (page.entries().isEmpty()) break;
            into.add(page);
        }
    }

    // ---------------------------------------------------------------- platforms

    private Page fetchPage(Session session, Platform platform, int number) throws IOException, InterruptedException {
        JsonHttp.RateLimiter limiter = session.limiters().get(platform);
        return switch (platform) {
            case SCORESABER -> parseScoreSaberPage(
                    JsonHttp.get(session.client(), String.format(SCORESABER_URL, number, PAGE_SIZE), limiter), number);
            case BEATLEADER -> parseBeatLeaderPage(
                    JsonHttp.get(session.client(), String.format(BEATLEADER_URL, number, PAGE_SIZE), limiter), number);
        };
    }

    /** ScoreSaber difficulty numbers: 1 Easy, 3 Normal, 5 Hard, 7 Expert, 9 Expert+. */
    private static final Map<Integer, String> SCORESABER_DIFFICULTIES = Map.of(
            1, "Easy", 3, "Normal", 5, "Hard", 7, "Expert", 9, "ExpertPlus");

    /** "_ExpertPlus_SoloStandard" → ExpertPlus, SoloStandard */
    private static final Pattern RAW_DIFFICULTY = Pattern.compile("_([A-Za-z]+)_([A-Za-z0-9]+)");

    static Page parseScoreSaberPage(JsonNode root, int number) {
        List<Entry> entries = new ArrayList<>();
        for (JsonNode item : root.path("data")) {
            JsonNode map = item.path("map");
            JsonNode diff = item.path("difficulty");
            JsonNode realm = item.path("realm");

            String difficulty = SCORESABER_DIFFICULTIES.getOrDefault(diff.path("difficulty").asInt(-1), "");
            String mode = text(diff, "gameMode");
            Matcher raw = RAW_DIFFICULTY.matcher(text(diff, "rawDifficulty"));
            if (raw.matches()) {
                if (difficulty.isEmpty()) difficulty = raw.group(1);
                if (mode.isEmpty()) mode = raw.group(2);
            }
            String characteristic = mode.startsWith("Solo") ? mode.substring(4) : mode;
            double stars = realm.has("stars") ? realm.path("stars").asDouble(0) : item.path("stars").asDouble(0);
            long rankedAt = parseInstant(realm.has("rankedAt") ? text(realm, "rankedAt") : text(item, "rankedDate"));

            RankedDifficulty rd = new RankedDifficulty(Platform.SCORESABER, characteristic, difficulty, stars,
                    text(item, "id"), rankedAt);
            entries.add(new Entry(text(map, "hash"), text(map, "songName"), text(map, "songSubName"),
                    text(map, "songAuthorName"), text(map, "levelAuthorName"), cleanKey(text(map, "bsid")),
                    text(map, "coverUrl"), map.path("bpm").asDouble(0), 0, rd));
        }
        int totalPages = root.path("metadata").path("totalPages").asInt(0);
        return new Page(Platform.SCORESABER, number, entries, totalPages);
    }

    static Page parseBeatLeaderPage(JsonNode root, int number) {
        List<Entry> entries = new ArrayList<>();
        for (JsonNode item : root.path("data")) {
            JsonNode song = item.path("song");
            JsonNode diff = item.path("difficulty");
            RankedDifficulty rd = new RankedDifficulty(Platform.BEATLEADER, text(diff, "modeName"),
                    text(diff, "difficultyName"), diff.path("stars").asDouble(0), text(item, "id"),
                    diff.path("rankedTime").asLong(0));
            entries.add(new Entry(text(song, "hash"), text(song, "name"), text(song, "subName"),
                    text(song, "author"), text(song, "mapper"), cleanKey(text(song, "id")),
                    text(song, "coverImage"), song.path("bpm").asDouble(0), song.path("duration").asInt(0), rd));
        }
        long total = root.path("metadata").path("total").asLong(0);
        int totalPages = total > 0 ? (int) Math.min(MAX_PAGES, (total + PAGE_SIZE - 1) / PAGE_SIZE) : 0;
        return new Page(Platform.BEATLEADER, number, entries, totalPages);
    }

    /** BeatSaver keys are hex. BeatLeader appends "x" for older map versions ("39984xx"): strip those. */
    private static final Pattern KEY = Pattern.compile("([0-9a-f]{1,8})x*");

    static String cleanKey(String raw) {
        Matcher m = KEY.matcher(raw.trim().toLowerCase(Locale.ROOT));
        return m.matches() ? m.group(1) : "";
    }

    /** ISO-8601 timestamp to epoch seconds; 0 if blank or unparseable. */
    static long parseInstant(String iso) {
        if (iso == null || iso.isBlank()) return 0;
        try {
            return Instant.parse(iso.trim()).getEpochSecond();
        } catch (DateTimeParseException e) {
            return 0;
        }
    }

    // ---------------------------------------------------------------- merging

    /** Mutable form of {@link RankedSong} used while merging both platforms. */
    private static final class SongBuilder {
        private final String hash;
        private String name = "";
        private String subName = "";
        private String artist = "";
        private String mapper = "";
        private String key = "";
        private String coverUrl = "";
        private double bpm;
        private int duration;
        private final Set<Platform> rankedOn = EnumSet.noneOf(Platform.class);
        /** platform + mode + difficulty → difficulty; the first one listed wins */
        private final Map<String, RankedDifficulty> difficulties = new LinkedHashMap<>();

        private SongBuilder(String hash) {
            this.hash = hash;
        }

        private RankedSong build() {
            long rankedAt = difficulties.values().stream().mapToLong(RankedDifficulty::rankedAt)
                    .filter(t -> t > 0).min().orElse(0);
            return new RankedSong(hash, name, subName, artist, mapper, key, coverUrl, bpm, duration, rankedAt,
                    rankedOn, List.copyOf(difficulties.values()));
        }
    }

    /** Merges per-platform entries into songs, in the given order; blank fields are filled from later entries. */
    static List<RankedSong> merge(List<Entry> entries) {
        Map<String, SongBuilder> songs = new LinkedHashMap<>();
        for (Entry e : entries) {
            if (e.hash().isEmpty()) continue;
            SongBuilder song = songs.computeIfAbsent(e.hash().toLowerCase(Locale.ROOT), SongBuilder::new);
            RankedDifficulty d = e.difficulty();
            song.rankedOn.add(d.platform());
            song.difficulties.putIfAbsent(d.platform() + "/" + d.characteristic() + "/" + d.difficulty(), d);
            if (song.name.isEmpty()) song.name = e.name();
            if (song.subName.isEmpty()) song.subName = e.subName();
            if (song.artist.isEmpty()) song.artist = e.artist();
            if (song.mapper.isEmpty()) song.mapper = e.mapper();
            if (song.key.isEmpty()) song.key = e.key();
            if (song.coverUrl.isEmpty()) song.coverUrl = e.coverUrl();
            if (song.bpm <= 0) song.bpm = e.bpm();
            if (song.duration <= 0) song.duration = e.duration();
        }
        List<RankedSong> result = new ArrayList<>(songs.size());
        for (SongBuilder song : songs.values()) result.add(song.build());
        result.sort(Comparator.comparing((RankedSong s) -> s.name().toLowerCase(Locale.ROOT)).thenComparing(RankedSong::hash));
        return result;
    }

    // ---------------------------------------------------------------- waiting for pages

    /**
     * Waits for the next finished page, unwrapping its exception if it failed. While waiting,
     * reports platforms that are paused by a rate limit, so the wait is visible.
     */
    private static Page next(ExecutorCompletionService<Page> fetches, Map<Platform, JsonHttp.RateLimiter> limiters,
                             ProgressListener progress) throws IOException, InterruptedException {
        while (true) {
            Future<Page> future = fetches.poll(500, TimeUnit.MILLISECONDS);
            if (future != null) return unwrap(future);
            for (Map.Entry<Platform, JsonHttp.RateLimiter> e : limiters.entrySet()) {
                long secondsLeft = TimeUnit.NANOSECONDS.toSeconds(e.getValue().pausedNanosLeft() + 999_999_999L);
                if (secondsLeft > 0) notifyRateLimited(progress, e.getKey(), (int) secondsLeft);
            }
        }
    }

    private static Page unwrap(Future<Page> future) throws IOException, InterruptedException {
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

    private static void notifyRateLimited(ProgressListener l, Platform platform, int secondsLeft) {
        try { l.onRateLimited(platform, secondsLeft); } catch (RuntimeException ignored) { }
    }

    // ---------------------------------------------------------------- JSON

    /** Null-safe, trimmed text value ("" if missing or null). */
    static String text(JsonNode node, String field) {
        JsonNode value = node.path(field);
        if (value.isMissingNode() || value.isNull()) return "";
        return value.asText("").trim();
    }

}
