package io.github.marhotiewer;

/**
 * A player's best score on one ranked leaderboard (one difficulty of one map on one platform).
 *
 * @param leaderboardId the platform's leaderboard id, the same as {@link RankedDifficulty#leaderboardId()}
 * @param hash          lowercase level hash
 * @param accuracy      0..1 (ScoreSaber: base score / max score, as ScoreSaber shows it), or -1 if unknown
 * @param rank          rank on the leaderboard
 * @param modifiers     e.g. "FS,GN" ("" for none)
 * @param timeSet       when it was set, in epoch seconds (0 if unknown)
 */
public record PlayerScore(Platform platform, String leaderboardId, String hash, String characteristic, String difficulty,
                          double accuracy, double pp, int rank, int missedNotes, int badCuts, boolean fullCombo,
                          String modifiers, long timeSet) {

    public PlayerScore {
        leaderboardId = leaderboardId == null ? "" : leaderboardId;
        hash = hash == null ? "" : hash.trim().toLowerCase(java.util.Locale.ROOT);
        characteristic = characteristic == null || characteristic.isBlank() ? "Standard" : characteristic;
        difficulty = RankedDifficulty.canonicalName(difficulty);
        if (!(accuracy >= 0) || accuracy > 1.5) accuracy = -1; // NaN or nonsense: unknown
        if (!(pp >= 0)) pp = 0;
        modifiers = modifiers == null ? "" : modifiers;
    }

    public boolean hasAccuracy() {
        return accuracy >= 0;
    }
}
