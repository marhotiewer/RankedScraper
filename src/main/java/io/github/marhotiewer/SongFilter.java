package io.github.marhotiewer;

import java.util.Locale;
import java.util.function.Predicate;

/**
 * Which ranked songs to show or download: by text, platform and star rating.
 *
 * <p>The star range applies to the difficulties ranked on the chosen platforms: a song matches
 * when at least one of them falls inside [minStars, maxStars]. Difficulties with an unknown
 * rating (0 stars) match only when minStars is 0. Immutable; use the {@code with...} methods.
 *
 * @param query    words that must all appear in the name, sub name, artist, mapper, key or hash ("" for any)
 * @param scope    which platforms count
 * @param minStars lowest star rating, 0 for no lower limit
 * @param maxStars highest star rating, {@link Double#POSITIVE_INFINITY} for no upper limit
 */
public record SongFilter(String query, Scope scope, double minStars, double maxStars) implements Predicate<RankedSong> {

    /** Which platform a song must be ranked on. */
    public enum Scope {
        ANY("Any platform"),
        SCORESABER("Ranked on ScoreSaber"),
        BEATLEADER("Ranked on BeatLeader"),
        BOTH("Ranked on both"),
        SCORESABER_ONLY("Only on ScoreSaber"),
        BEATLEADER_ONLY("Only on BeatLeader");

        private final String label;

        Scope(String label) {
            this.label = label;
        }

        @Override
        public String toString() {
            return label;
        }

        boolean includes(RankedSong s) {
            boolean ss = s.isRankedOn(Platform.SCORESABER);
            boolean bl = s.isRankedOn(Platform.BEATLEADER);
            return switch (this) {
                case ANY -> true;
                case SCORESABER -> ss;
                case BEATLEADER -> bl;
                case BOTH -> ss && bl;
                case SCORESABER_ONLY -> ss && !bl;
                case BEATLEADER_ONLY -> bl && !ss;
            };
        }

        /** Whether stars of this platform count for the star range. */
        public boolean counts(Platform p) {
            return switch (this) {
                case SCORESABER, SCORESABER_ONLY -> p == Platform.SCORESABER;
                case BEATLEADER, BEATLEADER_ONLY -> p == Platform.BEATLEADER;
                default -> true;
            };
        }

        /** The platforms that {@link #counts(Platform) count}, e.g. whose difficulties a playlist highlights. */
        public java.util.Set<Platform> platforms() {
            java.util.Set<Platform> set = java.util.EnumSet.noneOf(Platform.class);
            for (Platform p : Platform.values()) if (counts(p)) set.add(p);
            return set;
        }
    }

    /** Matches every ranked song. */
    public static final SongFilter ALL = new SongFilter("", Scope.ANY, 0, Double.POSITIVE_INFINITY);

    public SongFilter {
        query = query == null ? "" : query.trim();
        scope = scope == null ? Scope.ANY : scope;
        if (!(minStars >= 0)) minStars = 0;
        if (Double.isNaN(maxStars) || maxStars < 0) maxStars = Double.POSITIVE_INFINITY;
        if (minStars > maxStars) {
            double t = minStars;
            minStars = maxStars;
            maxStars = t;
        }
    }

    public SongFilter withQuery(String q) {
        return new SongFilter(q, scope, minStars, maxStars);
    }

    public SongFilter withScope(Scope s) {
        return new SongFilter(query, s, minStars, maxStars);
    }

    public SongFilter withStars(double min, double max) {
        return new SongFilter(query, scope, min, max);
    }

    /** True if the star range limits anything. */
    public boolean hasStarRange() {
        return minStars > 0 || maxStars != Double.POSITIVE_INFINITY;
    }

    @Override
    public boolean test(RankedSong song) {
        return scope.includes(song) && matchesStars(song) && matchesQuery(song);
    }

    private boolean matchesStars(RankedSong song) {
        if (!hasStarRange()) return true;
        for (RankedDifficulty d : song.difficulties()) {
            if (scope.counts(d.platform()) && d.stars() >= minStars && d.stars() <= maxStars) return true;
        }
        return false;
    }

    private boolean matchesQuery(RankedSong song) {
        if (query.isEmpty()) return true;
        String haystack = String.join("\n", song.name(), song.subName(), song.artist(), song.mapper(),
                song.key(), song.hash()).toLowerCase(Locale.ROOT);
        for (String word : query.toLowerCase(Locale.ROOT).split("\\s+")) {
            if (!word.isEmpty() && !haystack.contains(word)) return false;
        }
        return true;
    }
}
