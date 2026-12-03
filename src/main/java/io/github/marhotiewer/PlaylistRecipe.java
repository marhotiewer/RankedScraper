package io.github.marhotiewer;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.function.Predicate;

/**
 * Which ranked maps go into a playlist, and in what order: platform and star range, whether you
 * have them installed, what you did on them (e.g. not full combo, accuracy below 95 %), an order
 * and a maximum. The recipe is saved inside the playlist, so the playlist can be made again later
 * with your newest scores.
 *
 * <p>Your scores are judged per difficulty: "not full combo" keeps exactly the difficulties you did
 * not full combo, and only those are listed for the map in the playlist (highlighted in game).
 * Immutable.
 *
 * @param scope         which platforms count
 * @param minStars      lowest star rating, 0 for no lower limit
 * @param maxStars      highest star rating, {@link Double#POSITIVE_INFINITY} for no upper limit
 * @param installed     installed maps, missing maps or both
 * @param play          what you did on the map (needs a linked account to be anything but ANY)
 * @param belowAccuracy keep only difficulties you played below this accuracy (0..1); 1 or more for no limit
 * @param order         the order of the maps in the playlist
 * @param limit         at most this many maps, 0 for no limit
 */
public record PlaylistRecipe(SongFilter.Scope scope, double minStars, double maxStars, Installed installed,
                             ScoreBook.PlayFilter play, double belowAccuracy, Order order, int limit) {

    /** Which maps by whether they are in your songs folder. */
    public enum Installed {
        ALL("All maps"), MISSING("Missing only"), INSTALLED("Installed only");

        private final String label;

        Installed(String label) {
            this.label = label;
        }

        @Override
        public String toString() {
            return label;
        }
    }

    /** The order of the maps in the playlist. */
    public enum Order {
        EASIEST("Easiest first"),
        HARDEST("Hardest first"),
        LOWEST_ACCURACY("Lowest accuracy first"),
        NEWEST("Newest ranked first");

        private final String label;

        Order(String label) {
            this.label = label;
        }

        @Override
        public String toString() {
            return label;
        }
    }

    /** One map of the playlist and the difficulties chosen on it. */
    public record Pick(RankedSong song, List<RankedDifficulty> difficulties) {
        public Pick {
            difficulties = List.copyOf(difficulties);
        }
    }

    /** Every ranked map, easiest first. */
    public static final PlaylistRecipe ALL = new PlaylistRecipe(SongFilter.Scope.ANY, 0, Double.POSITIVE_INFINITY,
            Installed.ALL, ScoreBook.PlayFilter.ANY, 1, Order.EASIEST, 0);

    private static final JsonMapper JSON = new JsonMapper();

    public PlaylistRecipe {
        SongFilter stars = new SongFilter("", scope, minStars, maxStars); // same cleaning as everywhere else
        scope = stars.scope();
        minStars = stars.minStars();
        maxStars = stars.maxStars();
        installed = installed == null ? Installed.ALL : installed;
        play = play == null ? ScoreBook.PlayFilter.ANY : play;
        if (!(belowAccuracy > 0) || belowAccuracy >= 1) belowAccuracy = 1;
        order = order == null ? Order.EASIEST : order;
        limit = Math.max(0, limit);
    }

    /** True if the recipe looks at your scores, so it needs a linked account. */
    public boolean usesScores() {
        return play != ScoreBook.PlayFilter.ANY || belowAccuracy < 1 || order == Order.LOWEST_ACCURACY;
    }

    /**
     * The maps for the playlist, in order.
     *
     * @param songs       the ranked maps
     * @param scores      your scores (with no linked account, recipes that use scores match nothing)
     * @param isInstalled whether a map is in your songs folder
     */
    public List<Pick> build(List<RankedSong> songs, ScoreBook scores, Predicate<RankedSong> isInstalled) {
        if (usesScores() && scores.isEmpty()) return List.of();
        SongFilter filter = new SongFilter("", scope, minStars, maxStars);
        List<Pick> picks = new ArrayList<>();
        for (RankedSong song : songs) {
            if (!filter.withStars(0, Double.POSITIVE_INFINITY).test(song)) continue; // the platform; stars per difficulty below
            if (installed != Installed.ALL && isInstalled.test(song) != (installed == Installed.INSTALLED)) continue;
            List<RankedDifficulty> chosen = choose(song, scores);
            if (!chosen.isEmpty()) picks.add(new Pick(song, chosen));
        }
        picks.sort(comparator(scores));
        return limit > 0 && picks.size() > limit ? List.copyOf(picks.subList(0, limit)) : List.copyOf(picks);
    }

    /** The difficulties of the map that fit the recipe. */
    private List<RankedDifficulty> choose(RankedSong song, ScoreBook scores) {
        boolean scoreBased = play != ScoreBook.PlayFilter.ANY || belowAccuracy < 1;
        ScoreBook.SongStats stats = scoreBased ? scores.stats(song) : null;
        if (play == ScoreBook.PlayFilter.NOT_PLAYED && stats.isPlayed()) return List.of();
        if (play == ScoreBook.PlayFilter.UNPLAYED_DIFFICULTIES && !stats.isPlayed()) return List.of();

        List<RankedDifficulty> chosen = new ArrayList<>();
        for (RankedDifficulty d : song.difficulties()) {
            if (!counts(d)) continue;
            if (scoreBased) {
                if (!scores.linked().contains(d.platform())) continue; // nothing known about your play there
                PlayerScore s = scores.score(song, d);
                boolean ok = switch (play) {
                    case ANY, NOT_PLAYED -> true;
                    case PLAYED -> s != null;
                    case NOT_FULL_COMBO -> s != null && !s.fullCombo();
                    case UNPLAYED_DIFFICULTIES -> s == null;
                };
                if (!ok) continue;
                if (belowAccuracy < 1 && (s == null || !s.hasAccuracy() || s.accuracy() >= belowAccuracy)) continue;
            }
            chosen.add(d);
        }
        return chosen;
    }

    /** Whether the difficulty is on a chosen platform and inside the star range. */
    private boolean counts(RankedDifficulty d) {
        if (!scope.counts(d.platform())) return false;
        boolean range = minStars > 0 || maxStars != Double.POSITIVE_INFINITY;
        return !range || (d.stars() >= minStars && d.stars() <= maxStars);
    }

    private Comparator<Pick> comparator(ScoreBook scores) {
        Comparator<Pick> byName = Comparator.comparing(p -> p.song().displayName().toLowerCase(Locale.ROOT));
        return switch (order) {
            case EASIEST -> Comparator.comparingDouble(PlaylistRecipe::lowestStars).thenComparing(byName);
            case HARDEST -> Comparator.comparingDouble(PlaylistRecipe::highestStars).reversed().thenComparing(byName);
            case LOWEST_ACCURACY -> Comparator.<Pick>comparingDouble(p -> lowestAccuracy(p, scores))
                    .thenComparingDouble(PlaylistRecipe::lowestStars).thenComparing(byName);
            case NEWEST -> Comparator.<Pick>comparingLong(p -> p.song().rankedAt()).reversed().thenComparing(byName);
        };
    }

    private static double lowestStars(Pick p) {
        double min = Double.MAX_VALUE;
        for (RankedDifficulty d : p.difficulties()) if (d.stars() > 0) min = Math.min(min, d.stars());
        return min;
    }

    private static double highestStars(Pick p) {
        double max = 0;
        for (RankedDifficulty d : p.difficulties()) max = Math.max(max, d.stars());
        return max;
    }

    /** The lowest accuracy among the chosen difficulties; unplayed ones sort last. */
    private static double lowestAccuracy(Pick p, ScoreBook scores) {
        double min = 2;
        for (RankedDifficulty d : p.difficulties()) {
            PlayerScore s = scores.score(p.song(), d);
            if (s != null && s.hasAccuracy()) min = Math.min(min, s.accuracy());
        }
        return min;
    }

    // ---------------------------------------------------------------- description

    /**
     * A one-line summary, e.g. "Ranked on ScoreSaber, 6 to 9 stars, not full combo, accuracy below 95%".
     * Plain text: it is the playlist's description in game, whose fonts may lack symbols like ★.
     */
    public String describe() {
        List<String> parts = new ArrayList<>();
        parts.add(scope == SongFilter.Scope.ANY ? "All ranked maps" : scope.toString());
        if (minStars > 0 && maxStars != Double.POSITIVE_INFINITY) parts.add(stars(minStars) + " to " + stars(maxStars) + " stars");
        else if (minStars > 0) parts.add(stars(minStars) + " stars and up");
        else if (maxStars != Double.POSITIVE_INFINITY) parts.add("up to " + stars(maxStars) + " stars");
        if (installed != Installed.ALL) parts.add(installed.toString().toLowerCase(Locale.ROOT));
        if (play != ScoreBook.PlayFilter.ANY) parts.add(play.toString().toLowerCase(Locale.ROOT));
        if (belowAccuracy < 1) parts.add("accuracy below " + stars(belowAccuracy * 100) + "%");
        if (limit > 0) parts.add("at most " + limit + " maps");
        String text = String.join(", ", parts);
        return text.substring(0, 1).toUpperCase(Locale.ROOT) + text.substring(1);
    }

    private static String stars(double v) {
        return v == Math.rint(v) ? String.valueOf((long) v) : String.format(Locale.ROOT, "%.2f", v).replaceAll("0+$", "");
    }

    // ---------------------------------------------------------------- saving in a playlist

    /** The recipe as JSON, for the playlist's customData. */
    public ObjectNode toJson() {
        ObjectNode o = JSON.createObjectNode();
        o.put("version", 1);
        o.put("scope", scope.name());
        o.put("minStars", minStars);
        if (maxStars != Double.POSITIVE_INFINITY) o.put("maxStars", maxStars);
        o.put("installed", installed.name());
        o.put("play", play.name());
        if (belowAccuracy < 1) o.put("belowAccuracy", belowAccuracy);
        o.put("order", order.name());
        o.put("limit", limit);
        return o;
    }

    /** Reads a recipe saved by {@link #toJson}; unknown values fall back to the defaults. Null if there is none. */
    public static PlaylistRecipe fromJson(JsonNode o) {
        if (o == null || !o.isObject()) return null;
        return new PlaylistRecipe(
                enumOf(SongFilter.Scope.class, o.path("scope").asText(), SongFilter.Scope.ANY),
                o.path("minStars").asDouble(0),
                o.has("maxStars") ? o.path("maxStars").asDouble() : Double.POSITIVE_INFINITY,
                enumOf(Installed.class, o.path("installed").asText(), Installed.ALL),
                enumOf(ScoreBook.PlayFilter.class, o.path("play").asText(), ScoreBook.PlayFilter.ANY),
                o.path("belowAccuracy").asDouble(1),
                enumOf(Order.class, o.path("order").asText(), Order.EASIEST),
                o.path("limit").asInt(0));
    }

    private static <E extends Enum<E>> E enumOf(Class<E> type, String name, E fallback) {
        try {
            return Enum.valueOf(type, name);
        } catch (IllegalArgumentException e) {
            return fallback;
        }
    }
}
