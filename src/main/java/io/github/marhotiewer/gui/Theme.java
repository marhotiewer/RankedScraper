package io.github.marhotiewer.gui;

import com.formdev.flatlaf.FlatLaf;
import com.formdev.flatlaf.util.UIScale;
import io.github.marhotiewer.Platform;

import javax.swing.UIManager;
import javax.swing.border.EmptyBorder;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;

/**
 * The look of the GUI: spacing, colors and fonts. Colors are looked up when painting, so a theme
 * switch takes effect on the next repaint; never cache them in fields.
 */
final class Theme {

    /** Between related controls. */
    static final int GAP = 8;
    /** Between sections. */
    static final int SECTION = 16;
    /** Around pages and dialogs. */
    static final int MARGIN = 24;
    /** Corner radius of cards. */
    static final int ARC = 16;

    static final Color SCORESABER = new Color(0xF2C14E);
    static final Color BEATLEADER = new Color(0xC08CFF);
    static final Color SUCCESS = new Color(0x34C77B);
    static final Color WARNING = new Color(0xF5A524);
    static final Color DANGER = new Color(0xF25F5C);

    private static volatile Color accent = new Color(Settings.Accent.VIOLET.rgb);

    private Theme() {
    }

    static void setAccent(Color c) {
        accent = c;
    }

    static Color accent() {
        return accent;
    }

    static boolean isDark() {
        return FlatLaf.isLafDark();
    }

    /** Scales a pixel size for the user's font/DPI setting. */
    static int px(int value) {
        return UIScale.scale(value);
    }

    static float px(float value) {
        return UIScale.scale(value);
    }

    static Dimension px(int w, int h) {
        return new Dimension(px(w), px(h));
    }

    static EmptyBorder pad(int top, int left, int bottom, int right) {
        return new EmptyBorder(px(top), px(left), px(bottom), px(right));
    }

    static EmptyBorder pad(int all) {
        return pad(all, all, all, all);
    }

    // ---------------------------------------------------------------- colors

    static Color background() {
        return UIManager.getColor("Panel.background");
    }

    static Color card() {
        return isDark() ? mix(background(), Color.WHITE, 0.045) : Color.WHITE;
    }

    static Color cardHover() {
        return isDark() ? mix(background(), Color.WHITE, 0.085) : mix(Color.WHITE, Color.BLACK, 0.035);
    }

    static Color border() {
        return isDark() ? mix(background(), Color.WHITE, 0.10) : mix(background(), Color.BLACK, 0.09);
    }

    static Color sidebar() {
        return isDark() ? mix(background(), Color.BLACK, 0.28) : mix(background(), Color.BLACK, 0.035);
    }

    static Color text() {
        return UIManager.getColor("Label.foreground");
    }

    static Color dim() {
        return isDark() ? mix(text(), background(), 0.42) : mix(text(), background(), 0.45);
    }

    /** Background for empty tracks of bars and rings. */
    static Color track() {
        return isDark() ? mix(background(), Color.WHITE, 0.10) : mix(background(), Color.BLACK, 0.08);
    }

    static Color platform(Platform p) {
        return p == Platform.SCORESABER ? SCORESABER : BEATLEADER;
    }

    /** One color per download status, the same everywhere it is shown. */
    static Color status(AppState.Status status) {
        return switch (status) {
            case INSTALLED -> SUCCESS;
            case MISSING -> dim();
            case QUEUED, DOWNLOADING -> accent();
            case FAILED -> DANGER;
            case NOT_FOUND -> WARNING;
        };
    }

    /** The game's usual difficulty colors. */
    static Color difficulty(String difficulty) {
        return switch (difficulty) {
            case "Easy" -> new Color(0x3CC48C);
            case "Normal" -> new Color(0x59B0F4);
            case "Hard" -> new Color(0xFF9F43);
            case "Expert" -> new Color(0xF25F5C);
            case "ExpertPlus" -> new Color(0xB77BFF);
            default -> new Color(0x9AA0A6);
        };
    }

    static Color withAlpha(Color c, int alpha) {
        return new Color(c.getRed(), c.getGreen(), c.getBlue(), Math.clamp(alpha, 0, 255));
    }

    /** a blended towards b by t (0..1). */
    static Color mix(Color a, Color b, double t) {
        double u = 1 - t;
        return new Color((int) Math.round(a.getRed() * u + b.getRed() * t),
                (int) Math.round(a.getGreen() * u + b.getGreen() * t),
                (int) Math.round(a.getBlue() * u + b.getBlue() * t));
    }

    /** A pleasant color derived from a string, for cover placeholders. */
    static Color hashColor(String s) {
        float hue = (s.hashCode() & 0xFFFF) / 65535f;
        return Color.getHSBColor(hue, 0.45f, isDark() ? 0.55f : 0.75f);
    }

    // ---------------------------------------------------------------- fonts and painting

    static Font font(int style, float sizeDelta) {
        Font base = UIManager.getFont("Label.font");
        return base.deriveFont(style, base.getSize2D() + sizeDelta);
    }

    static Graphics2D smooth(Graphics2D g) {
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
        g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
        return g;
    }

    /** Draws text centered in the box. */
    static void drawCentered(Graphics2D g, String text, int x, int y, int w, int h) {
        FontMetrics fm = g.getFontMetrics();
        g.drawString(text, x + (w - fm.stringWidth(text)) / 2, y + (h - fm.getHeight()) / 2 + fm.getAscent());
    }

    /** The text shortened with "…" to fit the width. */
    static String ellipsize(String text, FontMetrics fm, int width) {
        if (fm.stringWidth(text) <= width) return text;
        String dots = "…";
        int end = text.length();
        while (end > 0 && fm.stringWidth(text.substring(0, end) + dots) > width) end--;
        if (end > 0 && Character.isHighSurrogate(text.charAt(end - 1))) end--;
        return text.substring(0, end) + dots;
    }
}
