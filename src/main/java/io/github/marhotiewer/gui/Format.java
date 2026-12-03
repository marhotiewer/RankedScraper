package io.github.marhotiewer.gui;

import java.text.NumberFormat;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.FormatStyle;
import java.util.Locale;

/** Text formatting for the GUI: numbers, stars, sizes, durations and dates. */
final class Format {

    private static final DateTimeFormatter DATE = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM);

    private Format() {
    }

    /** 2848 → "2,848" (in the user's locale). */
    static String count(long n) {
        return NumberFormat.getIntegerInstance().format(n);
    }

    /** "1 map", "2 maps" */
    static String plural(long n, String singular, String plural) {
        return count(n) + " " + (n == 1 ? singular : plural);
    }

    /** 12.034 → "12.03", 0 → "–" */
    static String stars(double stars) {
        return stars > 0 ? String.format(Locale.ROOT, "%.2f", stars) : "–";
    }

    /** 7 → "7", 7.5 → "7.5", 7.25 → "7.25": at most two decimals, no trailing zeros. */
    static String number(double v) {
        String s = String.format(Locale.ROOT, "%.2f", v);
        return s.contains(".") ? s.replaceAll("0+$", "").replaceAll("\\.$", "") : s;
    }

    /** 170 → "170", 172.5 → "172.5", 0 → "–" */
    static String bpm(double bpm) {
        if (bpm <= 0) return "–";
        return bpm == Math.rint(bpm) ? String.valueOf((long) bpm) : String.format(Locale.ROOT, "%.1f", bpm);
    }

    /** 257 → "4:17", 0 → "–" */
    static String length(int seconds) {
        if (seconds <= 0) return "–";
        return seconds / 60 + ":" + String.format(Locale.ROOT, "%02d", seconds % 60);
    }

    /** Epoch seconds → "Nov 15, 2026" (user's locale), 0 → "–" */
    static String date(long epochSeconds) {
        if (epochSeconds <= 0) return "–";
        return DATE.format(LocalDate.ofInstant(Instant.ofEpochSecond(epochSeconds), ZoneId.systemDefault()));
    }

    static String bytes(long bytes) {
        if (bytes < 1024) return bytes + " B";
        double kb = bytes / 1024.0;
        if (kb < 1024) return String.format(Locale.ROOT, "%.0f KB", kb);
        double mb = kb / 1024;
        if (mb < 1024) return String.format(Locale.ROOT, mb < 10 ? "%.1f MB" : "%.0f MB", mb);
        return String.format(Locale.ROOT, "%.2f GB", mb / 1024);
    }

    /** "just now", "5 minutes ago", "3 hours ago", "2 days ago" */
    static String ago(Instant then) {
        if (then == null) return "never";
        long s = Math.max(0, Duration.between(then, Instant.now()).toSeconds());
        if (s < 60) return "just now";
        long m = s / 60;
        if (m < 60) return m + (m == 1 ? " minute ago" : " minutes ago");
        long h = m / 60;
        if (h < 48) return h + (h == 1 ? " hour ago" : " hours ago");
        long d = h / 24;
        return d + " days ago";
    }

    /** Seconds → "1 h 5 min", "4 min", "35 s" */
    static String eta(long seconds) {
        if (seconds < 0) return "–";
        if (seconds < 60) return seconds + " s";
        long m = seconds / 60;
        if (m < 60) return m + " min";
        return m / 60 + " h " + m % 60 + " min";
    }

    /** 0.957926 → "95.79%", unknown (negative) → "–" */
    static String accuracy(double fraction) {
        return fraction < 0 ? "–" : String.format(Locale.ROOT, "%.2f%%", fraction * 100);
    }

    /** 0.0046 → "0.5%", 0.123 → "12%", 1 → "100%"; never rounds a partial value to 0% or 100%. */
    static String percent(double fraction) {
        double p = Math.clamp(fraction, 0, 1) * 100;
        if (p > 0 && p < 10) return String.format(Locale.ROOT, "%.1f%%", Math.max(0.1, p));
        if (p > 99 && p < 100) return String.format(Locale.ROOT, "%.1f%%", Math.min(99.9, p));
        return Math.round(p) + "%";
    }
}
