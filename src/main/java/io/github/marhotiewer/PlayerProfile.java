package io.github.marhotiewer;

/**
 * A player on one platform, as shown on their profile.
 *
 * @param id                     the platform's player id (on BeatLeader also Steam/Oculus ids resolve to it)
 * @param avatarUrl              profile picture URL ("" if none)
 * @param country                two-letter country code ("" if unknown)
 * @param rank                   global rank, 0 if unranked
 * @param countryRank            rank in the country, 0 if unranked
 * @param averageRankedAccuracy  0..1, 0 if unknown
 * @param rankedPlayCount        ranked maps played
 */
public record PlayerProfile(Platform platform, String id, String name, String avatarUrl, String country, double pp,
                            int rank, int countryRank, double averageRankedAccuracy, int rankedPlayCount) {

    public PlayerProfile {
        id = id == null ? "" : id.trim();
        name = name == null || name.isBlank() ? id : name.trim();
        avatarUrl = avatarUrl == null ? "" : avatarUrl;
        country = country == null ? "" : country;
    }

    /** The profile page on the platform's website. */
    public String profileUrl() {
        return platform == Platform.SCORESABER
                ? "https://scoresaber.com/u/" + id
                : "https://beatleader.xyz/u/" + id;
    }
}
