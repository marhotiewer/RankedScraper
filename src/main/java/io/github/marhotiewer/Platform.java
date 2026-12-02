package io.github.marhotiewer;

/** A leaderboard service that ranks Beat Saber maps. */
public enum Platform {
    SCORESABER("ScoreSaber", "SS"),
    BEATLEADER("BeatLeader", "BL");

    private final String displayName;
    private final String shortName;

    Platform(String displayName, String shortName) {
        this.displayName = displayName;
        this.shortName = shortName;
    }

    /** e.g. "ScoreSaber" */
    public String displayName() {
        return displayName;
    }

    /** e.g. "SS" */
    public String shortName() {
        return shortName;
    }

    /**
     * Parses "ss", "scoresaber", "bl", "beatleader" (any case).
     *
     * @throws IllegalArgumentException for anything else
     */
    public static Platform parse(String text) {
        String t = text == null ? "" : text.trim().toLowerCase(java.util.Locale.ROOT);
        return switch (t) {
            case "ss", "scoresaber" -> SCORESABER;
            case "bl", "beatleader" -> BEATLEADER;
            default -> throw new IllegalArgumentException("Unknown platform: " + text);
        };
    }
}
