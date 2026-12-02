package io.github.marhotiewer;

import com.formdev.flatlaf.util.UIScale;

import javax.swing.JComponent;
import javax.swing.UIManager;
import javax.swing.border.EmptyBorder;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;

/**
 * Shared look of the GUI: the spacing grid, colors, scaling helpers and the pill badge.
 * Package-private; only the GUI classes use it.
 */
@SuppressWarnings("serial") // Swing components are never serialized here
final class Ui {

    /** Between related controls. */
    static final int GAP = 8;
    /** Between sections. */
    static final int SECTION = 16;
    /** Around windows and dialogs. */
    static final int MARGIN = 20;

    static final Color SCORESABER_COLOR = new Color(0xF2C14E);
    static final Color BEATLEADER_COLOR = new Color(0xC08CFF);

    private Ui() {
    }

    /** Scales a pixel size for the user's font/DPI setting. */
    static int px(int value) {
        return UIScale.scale(value);
    }

    static Dimension px(Dimension size) {
        return UIScale.scale(size);
    }

    static EmptyBorder scaledBorder(int top, int left, int bottom, int right) {
        return new EmptyBorder(px(top), px(left), px(bottom), px(right));
    }

    /**
     * Text fields, buttons and the list reserve room around themselves for the focus ring, so
     * their visible edges sit slightly inward. Plain labels and the progress bar get the same
     * inset, so every visible left and right edge lines up exactly.
     */
    static EmptyBorder alignWithControls() {
        int inset = px(Math.max(0, UIManager.getInt("Component.focusWidth")));
        return new EmptyBorder(0, inset, 0, inset);
    }

    /** Secondary text color. */
    static Color dimColor() {
        return UIManager.getColor("Label.disabledForeground");
    }

    static <T extends JComponent> T dim(T c) {
        c.setForeground(dimColor());
        return c;
    }

    /** Tag color per difficulty, using the game's usual difficulty colors. */
    static Color difficultyColor(String difficulty) {
        return switch (difficulty) {
            case "Easy" -> new Color(0x5BD17D);
            case "Normal" -> new Color(0x5AB0FF);
            case "Hard" -> new Color(0xFFA64D);
            case "Expert" -> new Color(0xFF6B6B);
            default -> new Color(0xC08CFF); // Expert+
        };
    }

    /** Draws text exactly centered (horizontally and vertically) in a w×h box at (0, 0). */
    static void drawCentered(Graphics2D g2, String text, int w, int h) {
        FontMetrics fm = g2.getFontMetrics();
        g2.drawString(text, (w - fm.stringWidth(text)) / 2, (h - fm.getHeight()) / 2 + fm.getAscent());
    }

    /**
     * A small rounded tag with a tinted background, e.g. "SS" or "Expert+". With a fixed width,
     * tags line up in columns; an inactive tag keeps its space but draws nothing.
     */
    static final class Pill extends JComponent {
        private final String text;
        private final Color color;
        private boolean active = true;

        /** @param fixedWidth width in unscaled pixels, or 0 to fit the text */
        Pill(String text, Color color, int fixedWidth) {
            this.text = text;
            this.color = color;
            Font base = UIManager.getFont("Label.font");
            setFont(base.deriveFont(Font.BOLD, base.getSize2D() - 2f));
            int width = fixedWidth > 0 ? px(fixedWidth) : getFontMetrics(getFont()).stringWidth(text) + px(2 * GAP);
            Dimension size = new Dimension(width, px(18));
            setPreferredSize(size);
            setMinimumSize(size);
            setMaximumSize(size);
        }

        void setActive(boolean active) {
            this.active = active;
        }

        @Override
        protected void paintComponent(Graphics g) {
            if (!active) return;
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            int w = getWidth();
            int h = getHeight();
            g2.setColor(new Color(color.getRed(), color.getGreen(), color.getBlue(), 46));
            g2.fillRoundRect(0, 0, w, h, h, h);
            g2.setColor(color);
            g2.setFont(getFont());
            drawCentered(g2, text, w, h);
            g2.dispose();
        }
    }
}
