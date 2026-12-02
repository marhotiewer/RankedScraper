package io.github.marhotiewer;

/** A leaderboard service that ranks Beat Saber maps. */
public enum Platform {
    SCORESABER("ScoreSaber"),
    BEATLEADER("BeatLeader");

    private final String displayName;

    Platform(String displayName) {
        this.displayName = displayName;
    }

    /** e.g. "ScoreSaber" */
    public String displayName() {
        return displayName;
    }
}
