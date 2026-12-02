package io.github.marhotiewer.gui;

import javax.swing.JComponent;
import javax.swing.JLayeredPane;
import javax.swing.Timer;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.event.ComponentAdapter;
import java.awt.event.ComponentEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.geom.RoundRectangle2D;
import java.util.ArrayList;
import java.util.List;

import static io.github.marhotiewer.gui.Theme.px;

/**
 * A short notification card that slides in at the bottom right of the window and fades out by
 * itself. Click to dismiss. Several toasts stack upwards. Swing thread only.
 */
@SuppressWarnings("serial") // Swing components are never serialized here
final class Toast extends JComponent {

    enum Kind { INFO, SUCCESS, WARNING, ERROR }

    private static final int WIDTH = 340;
    private static final int SHOW_MILLIS = 5000;

    /** Hosts the toasts of one window in its layered pane. */
    static final class Host {
        private final JLayeredPane layer;
        private final List<Toast> toasts = new ArrayList<>();

        Host(JLayeredPane layer) {
            this.layer = layer;
            layer.addComponentListener(new ComponentAdapter() {
                @Override
                public void componentResized(ComponentEvent e) {
                    layout();
                }
            });
        }

        void show(Kind kind, String title, String message) {
            Toast t = new Toast(this, kind, title, message);
            toasts.add(t);
            if (toasts.size() > 4) toasts.getFirst().dismiss();
            layer.add(t, JLayeredPane.POPUP_LAYER);
            layout();
            t.start();
        }

        private void remove(Toast t) {
            toasts.remove(t);
            layer.remove(t);
            layer.repaint();
            layout();
        }

        private void layout() {
            int margin = px(20);
            int bottom = layer.getHeight() - px(48); // above the status bar
            for (int i = toasts.size() - 1; i >= 0; i--) {
                Toast t = toasts.get(i);
                int w = px(WIDTH);
                int h = t.preferredHeight(w);
                bottom -= h;
                t.setBounds(layer.getWidth() - w - margin, bottom, w, h);
                bottom -= px(10);
            }
            layer.repaint();
        }
    }

    private final Host host;
    private final Kind kind;
    private final String title;
    private final String message;
    private float alpha;
    private Timer timer;
    private long shownAt;

    private Toast(Host host, Kind kind, String title, String message) {
        this.host = host;
        this.kind = kind;
        this.title = title;
        this.message = message == null ? "" : message;
        setOpaque(false);
        setToolTipText("Click to dismiss");
        addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                dismiss();
            }
        });
    }

    private void start() {
        shownAt = System.currentTimeMillis();
        timer = new Timer(16, e -> tick());
        timer.start();
    }

    private void tick() {
        long age = System.currentTimeMillis() - shownAt;
        if (age < 200) {
            alpha = age / 200f;
        } else if (age < SHOW_MILLIS) {
            alpha = 1f;
        } else if (age < SHOW_MILLIS + 300) {
            alpha = 1f - (age - SHOW_MILLIS) / 300f;
        } else {
            dismiss();
            return;
        }
        repaint();
    }

    private void dismiss() {
        if (timer != null) timer.stop();
        host.remove(this);
    }

    private Color color() {
        return switch (kind) {
            case INFO -> Theme.accent();
            case SUCCESS -> Theme.SUCCESS;
            case WARNING -> Theme.WARNING;
            case ERROR -> Theme.DANGER;
        };
    }

    private Icons.Kind icon() {
        return switch (kind) {
            case INFO -> Icons.Kind.INFO;
            case SUCCESS -> Icons.Kind.CHECK;
            case WARNING, ERROR -> Icons.Kind.WARNING;
        };
    }

    private static final int MAX_LINES = 4;

    /**
     * Word-wraps the text to the width, at most {@value #MAX_LINES} lines. A word too long for one
     * line (such as a folder path) is broken where it has to be; text that does not fit ends in "…".
     */
    private List<String> wrap(String text, FontMetrics fm, int width) {
        List<String> words = new ArrayList<>();
        for (String word : text.split(" ")) {
            while (fm.stringWidth(word) > width && word.length() > 1) {
                int end = word.length() - 1;
                while (end > 1 && fm.stringWidth(word.substring(0, end)) > width) end--;
                words.add(word.substring(0, end));
                word = word.substring(end);
            }
            words.add(word);
        }
        List<String> lines = new ArrayList<>();
        StringBuilder line = new StringBuilder();
        int used = 0;
        for (String word : words) {
            String candidate = line.isEmpty() ? word : line + " " + word;
            if (fm.stringWidth(candidate) > width && !line.isEmpty()) {
                lines.add(line.toString());
                if (lines.size() == MAX_LINES) break;
                line = new StringBuilder(word);
            } else {
                line = new StringBuilder(candidate);
            }
            used++;
        }
        if (lines.size() < MAX_LINES && !line.isEmpty()) lines.add(line.toString());
        if (used < words.size() && !lines.isEmpty()) { // more text than fits: say so
            String last = lines.removeLast();
            String trimmed = last.replaceAll("[\\s.,:;]+$", ""); // no "available.…"
            lines.add(Theme.ellipsize(trimmed + "…", fm, width));
        }
        return lines;
    }

    private int textWidth(int w) {
        return w - px(16 + 22 + 12 + 16);
    }

    int preferredHeight(int w) {
        FontMetrics body = getFontMetrics(Theme.font(Font.PLAIN, -1));
        int lines = message.isEmpty() ? 0 : wrap(message, body, textWidth(w)).size();
        return px(14) + getFontMetrics(Theme.font(Font.BOLD, 0)).getHeight() + lines * body.getHeight() + px(14);
    }

    @Override
    protected void paintComponent(Graphics g) {
        Graphics2D g2 = Theme.smooth((Graphics2D) g.create());
        g2.setComposite(java.awt.AlphaComposite.SrcOver.derive(Math.clamp(alpha, 0f, 1f)));
        int w = getWidth();
        int h = getHeight();
        float arc = px(14f);
        // soft shadow
        for (int i = 4; i >= 1; i--) {
            g2.setColor(new Color(0, 0, 0, 12));
            g2.fill(new RoundRectangle2D.Float(-i + 2f, -i + 4f, w + 2f * i - 4, h + 2f * i - 6, arc + i, arc + i));
        }
        RoundRectangle2D shape = new RoundRectangle2D.Float(0.5f, 0.5f, w - 1f, h - 1f, arc, arc);
        g2.setColor(Theme.isDark() ? Theme.mix(Theme.background(), Color.WHITE, 0.09) : Color.WHITE);
        g2.fill(shape);
        g2.setColor(Theme.withAlpha(color(), 140));
        g2.setStroke(new BasicStroke(1f));
        g2.draw(shape);

        Icons.of(icon(), 22, color()).paintIcon(this, g2, px(16), px(14));

        int tx = px(16 + 22 + 12);
        int y = px(14);
        g2.setFont(Theme.font(Font.BOLD, 0));
        FontMetrics fm = g2.getFontMetrics();
        g2.setColor(Theme.text());
        g2.drawString(Theme.ellipsize(title, fm, textWidth(w)), tx, y + fm.getAscent());
        y += fm.getHeight();
        g2.setFont(Theme.font(Font.PLAIN, -1));
        fm = g2.getFontMetrics();
        g2.setColor(Theme.dim());
        for (String line : wrap(message, fm, textWidth(w))) {
            g2.drawString(Theme.ellipsize(line, fm, textWidth(w)), tx, y + fm.getAscent());
            y += fm.getHeight();
        }
        g2.dispose();
    }
}
