package io.github.marhotiewer.gui;

import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.Icon;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.ScrollPaneConstants;
import javax.swing.SwingConstants;
import java.awt.BasicStroke;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Image;
import java.awt.LayoutManager;
import java.awt.Rectangle;
import java.awt.TexturePaint;
import java.awt.geom.Arc2D;
import java.awt.geom.RoundRectangle2D;
import java.awt.image.BufferedImage;
import java.util.function.Supplier;

import static io.github.marhotiewer.gui.Theme.px;

/** Small building blocks shared by the pages. */
@SuppressWarnings("serial") // Swing components are never serialized here
final class Widgets {

    private Widgets() {
    }

    // ---------------------------------------------------------------- labels

    static JLabel title(String text) {
        JLabel l = new JLabel(text);
        l.setFont(Theme.font(Font.BOLD, 13));
        return l;
    }

    static JLabel heading(String text) {
        JLabel l = new JLabel(text);
        l.setFont(Theme.font(Font.BOLD, 2));
        return l;
    }

    /** Secondary text; the color follows the theme. */
    static JLabel dim(String text) {
        JLabel l = new JLabel(text) {
            @Override
            public Color getForeground() {
                return Theme.dim();
            }
        };
        return l;
    }

    static JLabel small(String text) {
        JLabel l = dim(text);
        l.setFont(Theme.font(Font.PLAIN, -1));
        return l;
    }

    /** A big number for stat tiles. */
    static JLabel number(String text) {
        JLabel l = new JLabel(text);
        l.setFont(Theme.font(Font.BOLD, 14));
        return l;
    }

    // ---------------------------------------------------------------- buttons

    static JButton button(String text, Icon icon, Runnable action) {
        JButton b = new JButton(text, icon);
        b.setIconTextGap(px(6));
        b.addActionListener(e -> action.run());
        return b;
    }

    /** The accented main action. Its color follows the accent, also after a theme change. */
    static JButton primary(String text, Icon icon, Runnable action) {
        JButton b = new PrimaryButton(text, icon);
        b.setIconTextGap(px(6));
        b.addActionListener(e -> action.run());
        return b;
    }

    /** Re-applies the accent color; kept for callers that change a button's state. */
    static void restylePrimary(JButton b) {
        if (b instanceof PrimaryButton p) p.applyStyle();
    }

    /** A button filled with the accent color. */
    static final class PrimaryButton extends JButton {
        PrimaryButton(String text, Icon icon) {
            super(text, icon);
            putClientProperty("JButton.buttonType", "roundRect");
            applyStyle();
        }

        void applyStyle() {
            putClientProperty("FlatLaf.style", "font: bold; foreground: #FFFFFF; disabledText: #FFFFFFAA;"
                    + "borderWidth: 0; focusWidth: 0; background: " + hex(Theme.accent()) + ";");
        }

        @Override
        public void updateUI() {
            if (getClientProperty("JButton.buttonType") != null) applyStyle(); // not yet set during construction
            super.updateUI();
        }
    }

    /** A borderless button that looks like a link or a toolbar icon. */
    static JButton flat(String text, Icon icon, Runnable action) {
        JButton b = button(text, icon, action);
        b.putClientProperty("JButton.buttonType", "toolBarButton");
        b.setFocusable(false);
        return b;
    }

    static String hex(Color c) {
        return String.format("#%02X%02X%02X", c.getRed(), c.getGreen(), c.getBlue());
    }

    // ---------------------------------------------------------------- layout

    /** A horizontal row of components without the edge gaps FlowLayout would add. */
    static JPanel row(int gap, JComponent... items) {
        JPanel row = transparent(null);
        row.setLayout(new BoxLayout(row, BoxLayout.X_AXIS));
        for (int i = 0; i < items.length; i++) {
            if (i > 0) row.add(Box.createHorizontalStrut(px(gap)));
            items[i].setAlignmentY(Component.CENTER_ALIGNMENT);
            row.add(items[i]);
        }
        return row;
    }

    /** A vertical stack, left aligned. */
    static JPanel column(int gap, JComponent... items) {
        JPanel col = transparent(null);
        col.setLayout(new BoxLayout(col, BoxLayout.Y_AXIS));
        for (int i = 0; i < items.length; i++) {
            if (i > 0) col.add(Box.createVerticalStrut(px(gap)));
            items[i].setAlignmentX(Component.LEFT_ALIGNMENT);
            col.add(items[i]);
        }
        return col;
    }

    static JPanel transparent(LayoutManager layout) {
        JPanel p = layout == null ? new JPanel() : new JPanel(layout);
        p.setOpaque(false);
        return p;
    }

    /** Centers a component in the available space. */
    static JPanel centered(JComponent c) {
        JPanel p = transparent(new GridBagLayout());
        p.add(c, new GridBagConstraints());
        return p;
    }

    /**
     * A vertical scroll pane without a border, for a page's content. While the scrollbar shows, the
     * content's right padding shrinks by the scrollbar's width, so the scrollbar sits in the margin
     * and the content's right edge stays exactly where it is on pages that don't scroll.
     */
    static JScrollPane scroll(JComponent content) {
        java.awt.Insets base = content.getBorder() != null ? content.getBorder().getBorderInsets(content) : new java.awt.Insets(0, 0, 0, 0);
        JScrollPane sp = new JScrollPane(content) {
            @Override
            public void doLayout() {
                super.doLayout();
                javax.swing.JScrollBar bar = getVerticalScrollBar();
                int right = bar.isVisible() ? Math.max(0, base.right - bar.getWidth()) : base.right;
                java.awt.Insets now = content.getBorder() != null ? content.getBorder().getBorderInsets(content) : null;
                if (now == null || now.right != right) {
                    content.setBorder(new javax.swing.border.EmptyBorder(base.top, base.left, base.bottom, right));
                    content.revalidate();
                }
            }
        };
        sp.setBorder(BorderFactory.createEmptyBorder());
        sp.setHorizontalScrollBarPolicy(ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
        sp.getVerticalScrollBar().setUnitIncrement(px(24));
        sp.setOpaque(false);
        sp.getViewport().setOpaque(false);
        return sp;
    }

    /** A panel that tracks the viewport width, so content wraps instead of scrolling sideways. */
    static class WidthTrackingPanel extends JPanel implements javax.swing.Scrollable {
        WidthTrackingPanel(LayoutManager layout) {
            super(layout);
            setOpaque(false);
        }

        @Override
        public Dimension getPreferredScrollableViewportSize() {
            return getPreferredSize();
        }

        @Override
        public int getScrollableUnitIncrement(Rectangle visible, int orientation, int direction) {
            return px(24);
        }

        @Override
        public int getScrollableBlockIncrement(Rectangle visible, int orientation, int direction) {
            return visible.height - px(48);
        }

        @Override
        public boolean getScrollableTracksViewportWidth() {
            return true;
        }

        @Override
        public boolean getScrollableTracksViewportHeight() {
            return getParent() != null && getParent().getHeight() > getPreferredSize().height;
        }
    }

    // ---------------------------------------------------------------- card

    /** A rounded surface with a hairline border; the main container of every page. */
    static class Card extends JPanel {
        Card(LayoutManager layout) {
            super(layout);
            setOpaque(false);
            setBorder(Theme.pad(Theme.SECTION + 2));
        }

        Card() {
            this(new BorderLayout(0, px(Theme.GAP + 4)));
        }

        Color fill() {
            return Theme.card();
        }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = Theme.smooth((Graphics2D) g.create());
            float arc = px((float) Theme.ARC);
            RoundRectangle2D shape = new RoundRectangle2D.Float(0.5f, 0.5f, getWidth() - 1f, getHeight() - 1f, arc, arc);
            g2.setColor(fill());
            g2.fill(shape);
            g2.setColor(Theme.border());
            g2.setStroke(new BasicStroke(1f));
            g2.draw(shape);
            g2.dispose();
            super.paintComponent(g);
        }
    }

    /** A card with a title row (title on the left, optional component on the right) above its body. */
    static Card card(String title, JComponent right, JComponent body) {
        Card c = new Card();
        JPanel head = transparent(new BorderLayout(px(Theme.GAP), 0));
        head.add(heading(title), BorderLayout.WEST);
        if (right != null) head.add(right, BorderLayout.EAST);
        c.add(head, BorderLayout.NORTH);
        c.add(body, BorderLayout.CENTER);
        return c;
    }

    // ---------------------------------------------------------------- pill

    /** A small rounded tag with a tinted background, e.g. "SS" or "Expert+". */
    static final class Pill extends JComponent {
        private String text;
        private Color color;
        private final int fixedWidth;

        /** @param fixedWidth width in unscaled pixels, or 0 to fit the text */
        Pill(String text, Color color, int fixedWidth) {
            this.text = text;
            this.color = color;
            this.fixedWidth = fixedWidth;
            setFont(Theme.font(Font.BOLD, -2));
        }

        void set(String text, Color color) {
            this.text = text;
            this.color = color;
            revalidate();
            repaint();
        }

        @Override
        public Dimension getPreferredSize() {
            int w = fixedWidth > 0 ? px(fixedWidth) : getFontMetrics(getFont()).stringWidth(text) + px(18);
            return new Dimension(w, px(20));
        }

        @Override
        public Dimension getMaximumSize() {
            return getPreferredSize();
        }

        @Override
        public Dimension getMinimumSize() {
            return getPreferredSize();
        }

        @Override
        protected void paintComponent(Graphics g) {
            paint((Graphics2D) g, text, color, 0, 0, getWidth(), getHeight(), getFont());
        }

        /** Paints a pill anywhere, e.g. inside a table cell renderer. */
        static void paint(Graphics2D g, String text, Color color, int x, int y, int w, int h, Font font) {
            if (text == null || text.isEmpty()) return;
            Graphics2D g2 = Theme.smooth((Graphics2D) g.create());
            g2.setColor(Theme.withAlpha(color, Theme.isDark() ? 50 : 38));
            g2.fillRoundRect(x, y, w, h, h, h);
            g2.setColor(Theme.isDark() ? color : Theme.mix(color, Color.BLACK, 0.25));
            g2.setFont(font);
            Theme.drawCentered(g2, text, x, y, w, h);
            g2.dispose();
        }

        static int width(String text, FontMetrics fm) {
            return fm.stringWidth(text) + px(18);
        }
    }

    // ---------------------------------------------------------------- segmented control

    /**
     * One rounded control split into equal-height segments, exactly one selected (like the sidebar's
     * Light / Dark switch). Same height, corners and border colors as a button, so it sits flush in a
     * row of buttons and fields. Click a segment to select it.
     */
    static final class Segmented extends JComponent {
        private final String[] labels;
        private final int minSegment;
        private final java.util.function.IntConsumer onSelect;
        private int selected;
        private int hover = -1;

        /** @param minSegment minimum segment width in unscaled pixels, so short labels get equal segments */
        Segmented(String[] labels, int selected, int minSegment, java.util.function.IntConsumer onSelect) {
            this.labels = labels.clone();
            this.selected = selected;
            this.minSegment = minSegment;
            this.onSelect = onSelect;
            setFont(Theme.font(Font.PLAIN, 0));
            setCursor(java.awt.Cursor.getPredefinedCursor(java.awt.Cursor.HAND_CURSOR));
            java.awt.event.MouseAdapter mouse = new java.awt.event.MouseAdapter() {
                @Override
                public void mousePressed(java.awt.event.MouseEvent e) {
                    int i = segmentAt(e.getX());
                    if (i >= 0 && i != Segmented.this.selected) {
                        setSelected(i);
                        Segmented.this.onSelect.accept(i);
                    }
                }

                @Override
                public void mouseMoved(java.awt.event.MouseEvent e) {
                    int i = segmentAt(e.getX());
                    if (i != hover) {
                        hover = i;
                        repaint();
                    }
                }

                @Override
                public void mouseExited(java.awt.event.MouseEvent e) {
                    hover = -1;
                    repaint();
                }
            };
            addMouseListener(mouse);
            addMouseMotionListener(mouse);
        }

        /** Selects a segment without notifying the listener. */
        void setSelected(int i) {
            selected = i;
            repaint();
        }

        int selected() {
            return selected;
        }

        private int segmentWidth(FontMetrics fm, int i) {
            return Math.max(px(minSegment), fm.stringWidth(labels[i]) + px(24));
        }

        /** Segment edges in pixels: edges[i]..edges[i + 1] is segment i; the last one ends at the width. */
        private int[] edges() {
            FontMetrics fm = getFontMetrics(Theme.font(Font.BOLD, 0)); // bold is the widest state
            int[] edges = new int[labels.length + 1];
            int natural = 0;
            for (int i = 0; i < labels.length; i++) natural += segmentWidth(fm, i);
            int x = 0;
            for (int i = 0; i < labels.length; i++) {
                edges[i] = x;
                x += (int) Math.round((double) segmentWidth(fm, i) * getWidth() / Math.max(1, natural));
            }
            edges[labels.length] = getWidth();
            return edges;
        }

        private int segmentAt(int x) {
            int[] e = edges();
            for (int i = 0; i < labels.length; i++) if (x >= e[i] && x < e[i + 1]) return i;
            return -1;
        }

        @Override
        public Dimension getPreferredSize() {
            FontMetrics fm = getFontMetrics(Theme.font(Font.BOLD, 0));
            int w = 0;
            for (int i = 0; i < labels.length; i++) w += segmentWidth(fm, i);
            return new Dimension(w, new JButton("X").getPreferredSize().height); // a button's height
        }

        @Override
        public Dimension getMaximumSize() {
            return getPreferredSize();
        }

        @Override
        public Dimension getMinimumSize() {
            return getPreferredSize();
        }

        @Override
        protected void paintComponent(java.awt.Graphics g) {
            Graphics2D g2 = Theme.smooth((Graphics2D) g.create());
            int w = getWidth();
            int h = getHeight();
            int arc = javax.swing.UIManager.getInt("Button.arc");
            Color fill = javax.swing.UIManager.getColor("Button.background");
            Color line = javax.swing.UIManager.getColor("Button.borderColor");
            if (fill == null) fill = Theme.card();
            if (line == null) line = Theme.border();
            g2.setColor(fill);
            g2.fillRoundRect(0, 0, w, h, arc, arc);

            int[] e = edges();
            int inset = px(2);
            for (int i = 0; i < labels.length; i++) {
                int x = e[i];
                int sw = e[i + 1] - e[i];
                if (i == selected || i == hover) {
                    g2.setColor(i == selected ? withAlpha(Theme.accent(), Theme.isDark() ? 70 : 45) : Theme.cardHover());
                    g2.fillRoundRect(x + inset, inset, sw - 2 * inset, h - 2 * inset, arc - inset, arc - inset);
                } else if (i > 0 && i - 1 != selected && i - 1 != hover) {
                    g2.setColor(line); // divider between two plain segments
                    g2.fillRect(x, h / 4, Math.max(1, px(1)), h / 2);
                }
                boolean on = i == selected;
                g2.setFont(Theme.font(on ? Font.BOLD : Font.PLAIN, 0));
                g2.setColor(on ? (Theme.isDark() ? Color.WHITE : Theme.mix(Theme.accent(), Color.BLACK, 0.35)) : Theme.text());
                Theme.drawCentered(g2, labels[i], x, 0, sw, h);
            }
            g2.setColor(line);
            g2.drawRoundRect(0, 0, w - 1, h - 1, arc, arc);
            g2.dispose();
        }

        private static Color withAlpha(Color c, int a) {
            return Theme.withAlpha(c, a);
        }
    }

    // ---------------------------------------------------------------- charts

    /** A donut showing a fraction, with a big label in the middle. */
    static final class Ring extends JComponent {
        private double fraction;
        private String label = "";
        private String sublabel = "";
        private final int size;

        Ring(int size) {
            this.size = size;
            Dimension d = new Dimension(px(size), px(size));
            setPreferredSize(d);
            setMinimumSize(d);
        }

        void set(double fraction, String label, String sublabel) {
            this.fraction = Math.clamp(fraction, 0, 1);
            this.label = label;
            this.sublabel = sublabel;
            repaint();
        }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = Theme.smooth((Graphics2D) g.create());
            int d = Math.min(getWidth(), getHeight());
            float stroke = px(14f);
            float inset = stroke / 2 + 1;
            float x = (getWidth() - d) / 2f + inset;
            float y = (getHeight() - d) / 2f + inset;
            float s = d - 2 * inset;
            g2.setStroke(new BasicStroke(stroke, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            g2.setColor(Theme.track());
            g2.draw(new Arc2D.Float(x, y, s, s, 0, 360, Arc2D.OPEN));
            if (fraction > 0) {
                g2.setColor(Theme.accent());
                g2.draw(new Arc2D.Float(x, y, s, s, 90, (float) (-360 * Math.max(fraction, 0.004)), Arc2D.OPEN));
            }
            g2.setColor(Theme.text());
            g2.setFont(Theme.font(Font.BOLD, 14));
            FontMetrics big = g2.getFontMetrics();
            Font smallFont = Theme.font(Font.PLAIN, -1);
            FontMetrics small = g2.getFontMetrics(smallFont);
            int gap = px(2);
            int blockH = big.getAscent() + gap + small.getHeight();
            int top = (getHeight() - blockH) / 2;
            g2.drawString(label, (getWidth() - big.stringWidth(label)) / 2, top + big.getAscent());
            g2.setColor(Theme.dim());
            g2.setFont(smallFont);
            g2.drawString(sublabel, (getWidth() - small.stringWidth(sublabel)) / 2, top + big.getAscent() + gap + small.getAscent());
            g2.dispose();
        }
    }

    /** A thin rounded progress line in a given color. */
    static final class Meter extends JComponent {
        private double fraction;
        private Supplier<Color> color;

        Meter(Supplier<Color> color) {
            this.color = color;
            setPreferredSize(new Dimension(px(120), px(8)));
            setMinimumSize(new Dimension(px(20), px(8)));
            setMaximumSize(new Dimension(Integer.MAX_VALUE, px(8)));
        }

        void setFraction(double f) {
            fraction = Double.isNaN(f) ? 0 : Math.clamp(f, 0, 1);
            repaint();
        }

        void setColor(Supplier<Color> c) {
            color = c;
            repaint();
        }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = Theme.smooth((Graphics2D) g.create());
            int h = Math.min(getHeight(), px(8));
            int y = (getHeight() - h) / 2;
            g2.setColor(Theme.track());
            g2.fillRoundRect(0, y, getWidth(), h, h, h);
            int w = (int) Math.round(getWidth() * fraction);
            if (w > 0) {
                g2.setColor(color.get());
                g2.fillRoundRect(0, y, Math.max(w, h), h, h, h);
            }
            g2.dispose();
        }
    }

    // ---------------------------------------------------------------- covers

    /**
     * Paints a cover image as a rounded tile, or a colored placeholder with a music note.
     * Filling the shape with the image as a texture keeps the rounded corners anti-aliased.
     */
    static void paintCover(Graphics2D g, Image image, String seed, int x, int y, int size, int arc) {
        Graphics2D g2 = Theme.smooth((Graphics2D) g.create());
        RoundRectangle2D tile = new RoundRectangle2D.Float(x, y, size, size, arc, arc);
        if (image instanceof BufferedImage img && img.getWidth() > 0) {
            g2.setPaint(new TexturePaint(img, new Rectangle(x, y, size, size)));
            g2.fill(tile);
        } else {
            Color base = Theme.hashColor(seed);
            g2.setPaint(new java.awt.GradientPaint(x, y, base, x + size, y + size, Theme.mix(base, Color.BLACK, 0.35)));
            g2.fill(tile);
            int icon = size / 2;
            g2.translate(x + (size - icon) / 2.0, y + (size - icon) / 2.0);
            g2.scale(icon / 24.0, icon / 24.0);
            g2.setColor(new Color(255, 255, 255, 170));
            g2.setStroke(new BasicStroke(2f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            Icons.draw(g2, Icons.Kind.MUSIC);
        }
        g2.dispose();
    }

    // ---------------------------------------------------------------- empty state

    /** A centered icon, title, text and optional buttons, for pages with nothing to show yet. */
    static JPanel emptyState(Icons.Kind icon, String title, String text, JComponent... actions) {
        JLabel iconLabel = new JLabel(Icons.of(icon, 44, Theme.accent()));
        JLabel t = new JLabel(title);
        t.setFont(Theme.font(Font.BOLD, 6));
        JLabel body = dim("<html><div style='text-align:center;width:" + px(340) + "px'>" + text + "</div></html>");
        body.setHorizontalAlignment(SwingConstants.CENTER);
        JPanel col = transparent(null);
        col.setLayout(new BoxLayout(col, BoxLayout.Y_AXIS));
        for (JComponent c : new JComponent[]{iconLabel, t, body}) {
            c.setAlignmentX(Component.CENTER_ALIGNMENT);
        }
        col.add(iconLabel);
        col.add(Box.createVerticalStrut(px(Theme.SECTION)));
        col.add(t);
        col.add(Box.createVerticalStrut(px(Theme.GAP)));
        col.add(body);
        if (actions.length > 0) {
            JPanel buttons = row(Theme.GAP, actions);
            buttons.setAlignmentX(Component.CENTER_ALIGNMENT);
            col.add(Box.createVerticalStrut(px(Theme.SECTION + 4)));
            col.add(buttons);
        }
        return centered(col);
    }
}
