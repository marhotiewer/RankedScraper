package io.github.marhotiewer;

import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * One ranked map (one level hash), with every ranked difficulty on every platform.
 *
 * @param hash         lowercase level hash (40 hex characters)
 * @param name         song name ("" if unknown)
 * @param subName      song sub name ("" if none)
 * @param artist       song author ("" if unknown)
 * @param mapper       level author ("" if unknown)
 * @param key          BeatSaver key, e.g. "4ffb6" ("" if unknown)
 * @param coverUrl     cover image URL ("" if unknown)
 * @param bpm          beats per minute, 0 if unknown
 * @param duration     length in seconds, 0 if unknown
 * @param rankedAt     earliest known ranked time in epoch seconds, 0 if unknown
 * @param rankedOn     the platforms it is ranked on (never empty, unmodifiable)
 * @param difficulties the ranked difficulties in {@link RankedDifficulty#GAME_ORDER} (unmodifiable)
 */
public record RankedSong(String hash, String name, String subName, String artist, String mapper,
                         String key, String coverUrl, double bpm, int duration, long rankedAt,
                         Set<Platform> rankedOn, List<RankedDifficulty> difficulties) {

    public RankedSong {
        hash = hash == null ? "" : hash.trim().toLowerCase(Locale.ROOT);
        name = nonNull(name);
        subName = nonNull(subName);
        artist = nonNull(artist);
        mapper = nonNull(mapper);
        key = nonNull(key).toLowerCase(Locale.ROOT);
        coverUrl = nonNull(coverUrl);
        if (!(bpm >= 0) || Double.isInfinite(bpm)) bpm = 0;
        duration = Math.max(0, duration);
        rankedAt = Math.max(0, rankedAt);

        // the platforms are those of the difficulties, plus any given explicitly
        EnumSet<Platform> platforms = EnumSet.noneOf(Platform.class);
        if (rankedOn != null) platforms.addAll(rankedOn);
        List<RankedDifficulty> diffs = new ArrayList<>(difficulties == null ? List.of() : difficulties);
        diffs.sort(RankedDifficulty.GAME_ORDER);
        for (RankedDifficulty d : diffs) platforms.add(d.platform());
        rankedOn = Collections.unmodifiableSet(platforms);
        difficulties = List.copyOf(diffs);
    }

    public boolean isRankedOn(Platform platform) {
        return rankedOn.contains(platform);
    }

    public boolean isRankedOnBoth() {
        return rankedOn.size() == Platform.values().length;
    }

    /** The song name, or the hash if the ranked lists had no name. */
    public String displayName() {
        return name.isEmpty() ? hash : name;
    }

    /** Highest star rating on this platform, 0 if not ranked there or unknown. */
    public double maxStars(Platform platform) {
        double max = 0;
        for (RankedDifficulty d : difficulties) {
            if (d.platform() == platform) max = Math.max(max, d.stars());
        }
        return max;
    }

    /** Highest star rating on any platform, 0 if unknown. */
    public double maxStars() {
        double max = 0;
        for (RankedDifficulty d : difficulties) max = Math.max(max, d.stars());
        return max;
    }

    /** The ranked difficulty names (game spelling) over all platforms and modes, easiest first. */
    public List<String> difficultyNames() {
        Set<String> names = new LinkedHashSet<>();
        difficulties.stream()
                .map(RankedDifficulty::difficulty)
                .sorted((a, b) -> Integer.compare(RankedDifficulty.rank(a), RankedDifficulty.rank(b)))
                .forEach(names::add);
        return List.copyOf(names);
    }

    /** The BeatSaver request command, e.g. "!bsr 4ffb6", or "" without a key. */
    public String bsrCommand() {
        return key.isEmpty() ? "" : "!bsr " + key;
    }

    private static String nonNull(String s) {
        return s == null ? "" : s.trim();
    }
}
