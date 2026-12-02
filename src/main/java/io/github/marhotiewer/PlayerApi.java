package io.github.marhotiewer;

import com.fasterxml.jackson.databind.JsonNode;

import java.io.FileNotFoundException;
import java.io.IOException;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static io.github.marhotiewer.RankedSongScraper.text;

/**
 * Public player data from ScoreSaber and BeatLeader: find players, read a profile and read every
 * ranked score. No login is needed: scores on both platforms are public.
 *
 * <p>The ids differ per platform: someone's ScoreSaber id may not be their BeatLeader id. On
 * BeatLeader, other linked ids (Steam, Oculus, ScoreSaber) also resolve to the player, so always
 * use the id of the returned profile.
 *
 * <p>Requests are paced like {@link RankedSongScraper} (5 per second per platform) with the same
 * retries and deadlines. Close the instance to release its connections. Thread-safe.
 * Interrupting the calling thread cancels a running call with InterruptedException.
 */
public final class PlayerApi implements AutoCloseable {

    /** Progress while reading scores. */
    @FunctionalInterface
    public interface ProgressListener {
        /** @param total estimated scores to read (may shrink at the end), 0 while unknown */
        void onProgress(int read, int total);
    }

    private static final int PAGE_SIZE = 100;
    private static final int MAX_PAGES = 500; // 50,000 scores: a safety cap against endless loops
    private static final Pattern PROFILE_LINK = Pattern.compile(
            "(?i)(?:scoresaber\\.com|beatleader\\.(?:xyz|com|net))/u/([A-Za-z0-9_-]+)");
    private static final Pattern PLAIN_ID = Pattern.compile("\\d{5,20}");

    private final HttpClient client = JsonHttp.newClient();
    private final Map<Platform, JsonHttp.RateLimiter> limiters = new EnumMap<>(Platform.class);

    public PlayerApi() {
        for (Platform p : Platform.values()) limiters.put(p, new JsonHttp.RateLimiter(5));
    }

    @Override
    public void close() {
        client.shutdownNow();
    }

    /**
     * Finds players for what the user typed: a profile link or id gives that one player (if it
     * exists), anything else searches by name.
     */
    public List<PlayerProfile> find(Platform platform, String input) throws IOException, InterruptedException {
        String query = input == null ? "" : input.trim();
        if (query.isEmpty()) return List.of();
        Optional<String> id = extractId(query);
        if (id.isPresent()) {
            try {
                return List.of(profile(platform, id.get()));
            } catch (FileNotFoundException e) {
                return List.of();
            }
        }
        String q = URLEncoder.encode(query, StandardCharsets.UTF_8);
        if (platform == Platform.SCORESABER) {
            JsonNode root;
            try {
                root = get(platform, "https://scoresaber.com/api/players?search=" + q);
            } catch (FileNotFoundException e) {
                return List.of(); // ScoreSaber answers 404 when nobody matches
            }
            List<PlayerProfile> list = new ArrayList<>();
            for (JsonNode p : root.path("players")) list.add(parseScoreSaberProfile(p));
            return list;
        }
        JsonNode root = get(platform, "https://api.beatleader.xyz/players?search=" + q + "&count=20");
        List<PlayerProfile> list = new ArrayList<>();
        for (JsonNode p : root.path("data")) list.add(parseBeatLeaderProfile(p));
        return list;
    }

    /** @throws FileNotFoundException if there is no such player */
    public PlayerProfile profile(Platform platform, String id) throws IOException, InterruptedException {
        String safe = URLEncoder.encode(id.trim(), StandardCharsets.UTF_8);
        return platform == Platform.SCORESABER
                ? parseScoreSaberProfile(get(platform, "https://scoresaber.com/api/player/" + safe + "/basic"))
                : parseBeatLeaderProfile(get(platform, "https://api.beatleader.xyz/player/" + safe + "?stats=true"));
    }

    /** Every ranked score of the player (their best per leaderboard). */
    public List<PlayerScore> rankedScores(Platform platform, String id, ProgressListener listener)
            throws IOException, InterruptedException {
        ProgressListener progress = listener != null ? listener : (read, total) -> { };
        String safe = URLEncoder.encode(id.trim(), StandardCharsets.UTF_8);
        List<PlayerScore> scores = new ArrayList<>();
        int total = 0;
        for (int page = 1; page <= MAX_PAGES; page++) {
            if (Thread.interrupted()) throw new InterruptedException();
            if (platform == Platform.SCORESABER) {
                // sorted by pp, so ranked scores come first: stop at the first page without one
                JsonNode root = get(platform, "https://scoresaber.com/api/player/" + safe
                        + "/scores?limit=" + PAGE_SIZE + "&sort=top&page=" + page);
                List<PlayerScore> ranked = parseScoreSaberScores(root);
                scores.addAll(ranked);
                total = Math.max(scores.size(), root.path("metadata").path("total").asInt(0));
                if (ranked.isEmpty() || root.path("playerScores").size() < PAGE_SIZE) break;
            } else {
                JsonNode root = get(platform, "https://api.beatleader.xyz/player/" + safe + "/scores?count=" + PAGE_SIZE
                        + "&sortBy=date&order=desc&type=ranked&page=" + page);
                List<PlayerScore> ranked = parseBeatLeaderScores(root);
                scores.addAll(ranked);
                total = root.path("metadata").path("total").asInt(scores.size());
                if (ranked.isEmpty() || scores.size() >= total) break;
            }
            notify(progress, scores.size(), total);
        }
        notify(progress, scores.size(), scores.size());
        return scores;
    }

    // ---------------------------------------------------------------- parsing (package-private for tests)

    /** The player id in a profile link, or the input itself if it is a plain numeric id. */
    static Optional<String> extractId(String input) {
        Matcher m = PROFILE_LINK.matcher(input);
        if (m.find()) return Optional.of(m.group(1));
        String t = input.trim();
        return PLAIN_ID.matcher(t).matches() ? Optional.of(t) : Optional.empty();
    }

    static PlayerProfile parseScoreSaberProfile(JsonNode p) {
        return new PlayerProfile(Platform.SCORESABER, text(p, "id"), text(p, "name"), text(p, "profilePicture"),
                text(p, "country"), p.path("pp").asDouble(0), p.path("rank").asInt(0), p.path("countryRank").asInt(0),
                p.path("scoreStats").path("averageRankedAccuracy").asDouble(0) / 100.0,
                p.path("scoreStats").path("rankedPlayCount").asInt(0));
    }

    static PlayerProfile parseBeatLeaderProfile(JsonNode p) {
        return new PlayerProfile(Platform.BEATLEADER, text(p, "id"), text(p, "name"), text(p, "avatar"),
                text(p, "country"), p.path("pp").asDouble(0), p.path("rank").asInt(0), p.path("countryRank").asInt(0),
                p.path("scoreStats").path("averageRankedAccuracy").asDouble(0),
                p.path("scoreStats").path("rankedPlayCount").asInt(0));
    }

    /** The ranked scores on a ScoreSaber scores page (unranked ones are skipped). */
    static List<PlayerScore> parseScoreSaberScores(JsonNode root) {
        List<PlayerScore> list = new ArrayList<>();
        for (JsonNode item : root.path("playerScores")) {
            JsonNode s = item.path("score");
            JsonNode lb = item.path("leaderboard");
            if (!lb.path("ranked").asBoolean(false)) continue;
            JsonNode diff = lb.path("difficulty");
            String difficulty = switch (diff.path("difficulty").asInt(-1)) {
                case 1 -> "Easy";
                case 3 -> "Normal";
                case 5 -> "Hard";
                case 7 -> "Expert";
                case 9 -> "ExpertPlus";
                default -> "";
            };
            String mode = text(diff, "gameMode");
            String characteristic = mode.startsWith("Solo") ? mode.substring(4) : mode;
            long max = lb.path("maxScore").asLong(0);
            double accuracy = max > 0 ? (double) s.path("baseScore").asLong(0) / max : -1; // as ScoreSaber shows it
            list.add(new PlayerScore(Platform.SCORESABER, text(lb, "id"), text(lb, "songHash"), characteristic, difficulty,
                    accuracy, s.path("pp").asDouble(0), s.path("rank").asInt(0), s.path("missedNotes").asInt(0),
                    s.path("badCuts").asInt(0), s.path("fullCombo").asBoolean(false), text(s, "modifiers"),
                    RankedSongScraper.parseInstant(text(s, "timeSet"))));
        }
        return list;
    }

    static List<PlayerScore> parseBeatLeaderScores(JsonNode root) {
        List<PlayerScore> list = new ArrayList<>();
        for (JsonNode s : root.path("data")) {
            JsonNode lb = s.path("leaderboard");
            JsonNode diff = lb.path("difficulty");
            String leaderboardId = text(s, "leaderboardId");
            if (leaderboardId.isEmpty()) leaderboardId = text(lb, "id");
            long time;
            try {
                time = Long.parseLong(text(s, "timeset"));
            } catch (NumberFormatException e) {
                time = s.path("timepost").asLong(0);
            }
            list.add(new PlayerScore(Platform.BEATLEADER, leaderboardId, text(lb.path("song"), "hash"),
                    text(diff, "modeName"), text(diff, "difficultyName"), s.path("accuracy").asDouble(-1),
                    s.path("pp").asDouble(0), s.path("rank").asInt(0), s.path("missedNotes").asInt(0),
                    s.path("badCuts").asInt(0), s.path("fullCombo").asBoolean(false), text(s, "modifiers"), time));
        }
        return list;
    }

    // ---------------------------------------------------------------- HTTP

    private JsonNode get(Platform platform, String url) throws IOException, InterruptedException {
        return JsonHttp.get(client, url, limiters.get(platform));
    }

    private static void notify(ProgressListener l, int read, int total) {
        try { l.onProgress(read, total); } catch (RuntimeException ignored) { }
    }
}
