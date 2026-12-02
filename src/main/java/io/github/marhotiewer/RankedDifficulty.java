package io.github.marhotiewer;

import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/**
 * One ranked difficulty of a map on one platform.
 *
 * @param platform       where it is ranked
 * @param characteristic the game mode, e.g. "Standard", "OneSaber", "Lawless"
 * @param difficulty     the game's internal name: Easy, Normal, Hard, Expert or ExpertPlus
 * @param stars          the platform's star rating, or 0 if unknown
 * @param leaderboardId  the platform's leaderboard id ("" if unknown), used for links
 * @param rankedAt       when it was ranked, in epoch seconds, or 0 if unknown
 */
public record RankedDifficulty(Platform platform, String characteristic, String difficulty, double stars,
                               String leaderboardId, long rankedAt) {

    /** The five difficulties in game order. */
    public static final List<String> ORDER = List.of("Easy", "Normal", "Hard", "Expert", "ExpertPlus");

    /** Platform, then Standard before other modes, then easiest to hardest. */
    public static final Comparator<RankedDifficulty> GAME_ORDER = Comparator
            .comparing(RankedDifficulty::platform)
            .thenComparing(d -> !"Standard".equals(d.characteristic()))
            .thenComparing(RankedDifficulty::characteristic)
            .thenComparingInt(d -> rank(d.difficulty()));

    public RankedDifficulty {
        characteristic = characteristic == null || characteristic.isBlank() ? "Standard" : characteristic;
        difficulty = canonicalName(difficulty);
        leaderboardId = leaderboardId == null ? "" : leaderboardId;
        if (!(stars >= 0) || Double.isInfinite(stars)) stars = 0; // also catches NaN
    }

    /** "Expert+" for ExpertPlus, otherwise the name itself. */
    public String displayName() {
        return displayName(difficulty);
    }

    /** "Expert+" for ExpertPlus, otherwise the name itself. */
    public static String displayName(String difficulty) {
        return "ExpertPlus".equals(difficulty) ? "Expert+" : difficulty;
    }

    /** 0 (Easy) to 4 (ExpertPlus); 5 for unknown names, so they sort last. */
    public static int rank(String difficulty) {
        int i = ORDER.indexOf(difficulty);
        return i < 0 ? ORDER.size() : i;
    }

    /** Fixes the case of known names ("expertplus" → "ExpertPlus", "Expert+" → "ExpertPlus"). */
    static String canonicalName(String name) {
        if (name == null) return "";
        String n = name.trim();
        if (n.equals("Expert+")) return "ExpertPlus";
        for (String known : ORDER) {
            if (known.equalsIgnoreCase(n)) return known;
        }
        return n;
    }

    /** Playlist (.bplist) spelling: lower camel case, e.g. "expertPlus". */
    public String playlistName() {
        return difficulty.isEmpty() ? "" : difficulty.substring(0, 1).toLowerCase(Locale.ROOT) + difficulty.substring(1);
    }
}
