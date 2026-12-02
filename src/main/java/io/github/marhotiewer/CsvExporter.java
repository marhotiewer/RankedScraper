package io.github.marhotiewer;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Collection;
import java.util.Locale;
import java.util.function.Predicate;

/**
 * Exports ranked songs as CSV (RFC 4180, UTF-8 with a byte-order mark so Excel reads it correctly).
 * Columns: hash, key, name, sub name, artist, mapper, ScoreSaber, BeatLeader, max stars per
 * platform, difficulties, BPM, length, ranked date, installed.
 */
public final class CsvExporter {

    private static final DateTimeFormatter DATE = DateTimeFormatter.ISO_LOCAL_DATE.withZone(ZoneOffset.UTC);

    private CsvExporter() {
    }

    /** @param installed tells which songs are installed */
    public static void write(Path file, Collection<RankedSong> songs, Predicate<RankedSong> installed) throws IOException {
        HashCache.writeAtomically(file, toCsv(songs, installed).getBytes(StandardCharsets.UTF_8));
    }

    static String toCsv(Collection<RankedSong> songs, Predicate<RankedSong> installed) {
        StringBuilder sb = new StringBuilder("\uFEFF");
        row(sb, "hash", "key", "name", "sub_name", "artist", "mapper", "scoresaber", "beatleader",
                "ss_max_stars", "bl_max_stars", "difficulties", "bpm", "length_seconds", "ranked_date", "installed");
        for (RankedSong s : songs) {
            row(sb, s.hash(), s.key(), s.name(), s.subName(), s.artist(), s.mapper(),
                    yesNo(s.isRankedOn(Platform.SCORESABER)), yesNo(s.isRankedOn(Platform.BEATLEADER)),
                    stars(s.maxStars(Platform.SCORESABER)), stars(s.maxStars(Platform.BEATLEADER)),
                    String.join(" ", s.difficultyNames().stream().map(RankedDifficulty::displayName).toList()),
                    s.bpm() > 0 ? stars(s.bpm()) : "", s.duration() > 0 ? String.valueOf(s.duration()) : "",
                    s.rankedAt() > 0 ? DATE.format(Instant.ofEpochSecond(s.rankedAt())) : "",
                    yesNo(installed.test(s)));
        }
        return sb.toString();
    }

    private static String yesNo(boolean b) {
        return b ? "yes" : "no";
    }

    private static String stars(double v) {
        if (v <= 0) return "";
        return v == Math.rint(v) ? String.valueOf((long) v) : String.format(Locale.ROOT, "%.2f", v);
    }

    private static void row(StringBuilder sb, String... cells) {
        for (int i = 0; i < cells.length; i++) {
            if (i > 0) sb.append(',');
            sb.append(escape(cells[i]));
        }
        sb.append("\r\n");
    }

    static String escape(String cell) {
        String c = cell == null ? "" : cell;
        // a leading = + - @ would make spreadsheet apps run it as a formula
        if (!c.isEmpty() && "=+-@".indexOf(c.charAt(0)) >= 0) c = "'" + c;
        if (c.contains(",") || c.contains("\"") || c.contains("\n") || c.contains("\r") || !c.equals(cell)) {
            return "\"" + c.replace("\"", "\"\"") + "\"";
        }
        return c;
    }
}
