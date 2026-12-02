package io.github.marhotiewer;

import java.util.Collection;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;

/**
 * A player's ranked scores, matched to the ranked maps: the score on each ranked difficulty and a
 * summary per map, plus the "your scores" filters. Scores are matched by leaderboard id, or by
 * hash, mode and difficulty when the ids differ (e.g. an older saved list).
 *
 * <p>Immutable apart from an internal summary cache; use from one thread (the GUI uses the Swing thread).
 */
public final class ScoreBook {

    /** The "your scores" filters. */
    public enum PlayFilter {
        ANY("All maps"),
        PLAYED("Played"),
        NOT_PLAYED("Not played"),
        NOT_FULL_COMBO("Not full combo"),
        UNPLAYED_DIFFICULTIES("Unplayed difficulties");

        private final String label;

        PlayFilter(String label) {
            this.label = label;
        }

        @Override
        public String toString() {
            return label;
        }
    }

    /**
     * What the player did on one map, over the platforms they linked.
     *
     * @param played      ranked difficulties played (counting each platform's leaderboard)
     * @param ranked      ranked difficulties on the linked platforms
     * @param best        the score with the highest accuracy, or null if not played
     * @param bestPp      the score with the most pp, or null if not played
     * @param lowestAcc   the lowest accuracy among played difficulties (0..1), or -1
     * @param notFullCombo how many played difficulties are not a full combo
     * @param lastPlayed  the newest score's time in epoch seconds, or 0
     */
    public record SongStats(int played, int ranked, PlayerScore best, PlayerScore bestPp, double lowestAcc,
                            int notFullCombo, long lastPlayed) {
        public boolean isPlayed() {
            return played > 0;
        }
    }

    public static final ScoreBook EMPTY = new ScoreBook(Set.of(), java.util.List.of());

    private final Set<Platform> linked;
    private final Map<String, PlayerScore> byLeaderboard = new HashMap<>();
    private final Map<String, PlayerScore> byChart = new HashMap<>();
    private final Map<String, SongStats> stats = new HashMap<>();
    private final int size;

    /** @param linked the platforms with a linked account (their ranked difficulties count as playable) */
    public ScoreBook(Set<Platform> linked, Collection<PlayerScore> scores) {
        this.linked = linked.isEmpty() ? Set.of() : EnumSet.copyOf(linked);
        for (PlayerScore s : scores) {
            if (!this.linked.contains(s.platform())) continue;
            byLeaderboard.put(s.platform() + "|" + s.leaderboardId(), s);
            byChart.put(chartKey(s.platform(), s.hash(), s.characteristic(), s.difficulty()), s);
        }
        size = byLeaderboard.size();
    }

    public boolean isEmpty() {
        return linked.isEmpty();
    }

    /** Scores held. */
    public int size() {
        return size;
    }

    public Set<Platform> linked() {
        return linked;
    }

    /** Ranked scores held for this platform. */
    public int count(Platform platform) {
        int n = 0;
        for (PlayerScore s : byLeaderboard.values()) if (s.platform() == platform) n++;
        return n;
    }

    /** Full-combo ranked scores held for this platform. */
    public int fullCombos(Platform platform) {
        int n = 0;
        for (PlayerScore s : byLeaderboard.values()) if (s.platform() == platform && s.fullCombo()) n++;
        return n;
    }

    /** The score on this ranked difficulty of the song, or null if not played. */
    public PlayerScore score(RankedSong song, RankedDifficulty d) {
        if (!linked.contains(d.platform())) return null;
        PlayerScore s = d.leaderboardId().isEmpty() ? null : byLeaderboard.get(d.platform() + "|" + d.leaderboardId());
        return s != null ? s : byChart.get(chartKey(d.platform(), song.hash(), d.characteristic(), d.difficulty()));
    }

    public SongStats stats(RankedSong song) {
        return stats.computeIfAbsent(song.hash(), h -> compute(song));
    }

    private SongStats compute(RankedSong song) {
        int played = 0;
        int ranked = 0;
        int notFc = 0;
        PlayerScore best = null;
        PlayerScore bestPp = null;
        double lowest = -1;
        long last = 0;
        for (RankedDifficulty d : song.difficulties()) {
            if (!linked.contains(d.platform())) continue;
            ranked++;
            PlayerScore s = score(song, d);
            if (s == null) continue;
            played++;
            if (!s.fullCombo()) notFc++;
            if (s.hasAccuracy() && (best == null || s.accuracy() > best.accuracy())) best = s;
            if (bestPp == null || s.pp() > bestPp.pp()) bestPp = s;
            if (s.hasAccuracy() && (lowest < 0 || s.accuracy() < lowest)) lowest = s.accuracy();
            last = Math.max(last, s.timeSet());
        }
        if (best == null) best = bestPp; // played, but no accuracy known
        return new SongStats(played, ranked, best, bestPp, lowest, notFc, last);
    }

    /**
     * Whether the song passes the filters. With no linked account everything passes.
     *
     * @param belowAccuracy keep only songs with a played difficulty under this accuracy (0..1); 1 or more for no limit
     */
    public boolean matches(RankedSong song, PlayFilter filter, double belowAccuracy) {
        if (isEmpty()) return true;
        SongStats s = stats(song);
        boolean ok = switch (filter) {
            case ANY -> true;
            case PLAYED -> s.isPlayed();
            case NOT_PLAYED -> !s.isPlayed();
            case NOT_FULL_COMBO -> s.notFullCombo() > 0;
            case UNPLAYED_DIFFICULTIES -> s.isPlayed() && s.played() < s.ranked();
        };
        if (!ok) return false;
        if (belowAccuracy < 1) return s.lowestAcc() >= 0 && s.lowestAcc() < belowAccuracy;
        return true;
    }

    private static String chartKey(Platform p, String hash, String characteristic, String difficulty) {
        return p + "|" + hash + "|" + characteristic.toLowerCase(java.util.Locale.ROOT) + "|" + difficulty;
    }
}
