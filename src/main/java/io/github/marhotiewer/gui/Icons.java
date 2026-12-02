package io.github.marhotiewer.gui;

import javax.swing.Icon;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Component;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.geom.Arc2D;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Line2D;
import java.awt.geom.Path2D;
import java.awt.geom.RoundRectangle2D;

/**
 * Small line icons drawn with Java2D on a 24-unit grid, so they stay sharp at any scale and
 * take their color from the component (or a fixed color). No image files or libraries needed.
 */
final class Icons {

    enum Kind {
        OVERVIEW, BROWSE, DOWNLOAD, ACTIVITY, SETTINGS, SEARCH, SYNC, FOLDER, STAR, CHECK, CLOSE,
        LINK, COPY, SUN, MOON, INFO, WARNING, MUSIC, PLAYLIST, CANCEL
    }

    private Icons() {
    }

    /** An icon in the component's foreground color. */
    static Icon of(Kind kind, int size) {
        return new Glyph(kind, size, null);
    }

    /** An icon in a fixed color. */
    static Icon of(Kind kind, int size, Color color) {
        return new Glyph(kind, size, color);
    }

    private record Glyph(Kind kind, int size, Color color) implements Icon {
        @Override
        public int getIconWidth() {
            return Theme.px(size);
        }

        @Override
        public int getIconHeight() {
            return Theme.px(size);
        }

        @Override
        public void paintIcon(Component c, Graphics g, int x, int y) {
            Graphics2D g2 = Theme.smooth((Graphics2D) g.create());
            try {
                Color fg = color != null ? color : c != null ? c.getForeground() : Theme.text();
                if (c != null && !c.isEnabled()) fg = Theme.withAlpha(fg, 110);
                g2.setColor(fg);
                g2.translate(x, y);
                double s = Theme.px(size) / 24.0;
                g2.scale(s, s);
                g2.setStroke(new BasicStroke(2f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
                draw(g2, kind);
            } finally {
                g2.dispose();
            }
        }
    }

    /** Draws on a 24×24 grid. */
    static void draw(Graphics2D g, Kind kind) {
        switch (kind) {
            case OVERVIEW -> {
                g.draw(new RoundRectangle2D.Double(3, 3, 7.5, 9, 3, 3));
                g.draw(new RoundRectangle2D.Double(13.5, 3, 7.5, 5.5, 3, 3));
                g.draw(new RoundRectangle2D.Double(3, 15, 7.5, 6, 3, 3));
                g.draw(new RoundRectangle2D.Double(13.5, 11.5, 7.5, 9.5, 3, 3));
            }
            case BROWSE -> {
                g.draw(new Line2D.Double(4, 6, 14, 6));
                g.draw(new Line2D.Double(4, 11, 14, 11));
                g.draw(new Line2D.Double(4, 16, 10, 16));
                g.draw(new Ellipse2D.Double(13, 15, 4.5, 4));
                g.draw(new Line2D.Double(17.5, 17, 17.5, 8));
                g.draw(new Line2D.Double(17.5, 8, 21, 9.5));
            }
            case DOWNLOAD -> {
                g.draw(new Line2D.Double(12, 3.5, 12, 15));
                Path2D head = new Path2D.Double();
                head.moveTo(7, 10.5);
                head.lineTo(12, 15.5);
                head.lineTo(17, 10.5);
                g.draw(head);
                Path2D tray = new Path2D.Double();
                tray.moveTo(4, 15.5);
                tray.lineTo(4, 19);
                tray.quadTo(4, 20.5, 5.5, 20.5);
                tray.lineTo(18.5, 20.5);
                tray.quadTo(20, 20.5, 20, 19);
                tray.lineTo(20, 15.5);
                g.draw(tray);
            }
            case ACTIVITY -> {
                Path2D p = new Path2D.Double();
                p.moveTo(3, 12);
                p.lineTo(7, 12);
                p.lineTo(10, 5);
                p.lineTo(14, 19);
                p.lineTo(17, 12);
                p.lineTo(21, 12);
                g.draw(p);
            }
            case SETTINGS -> {
                g.draw(new Ellipse2D.Double(9, 9, 6, 6));
                Path2D gear = new Path2D.Double();
                int teeth = 8;
                for (int i = 0; i < teeth * 2; i++) {
                    double a0 = Math.PI * 2 * i / (teeth * 2) - Math.PI / 16;
                    double a1 = Math.PI * 2 * (i + 1) / (teeth * 2) - Math.PI / 16;
                    double r = i % 2 == 0 ? 9.5 : 7.3;
                    double x0 = 12 + r * Math.cos(a0);
                    double y0 = 12 + r * Math.sin(a0);
                    if (i == 0) gear.moveTo(x0, y0); else gear.lineTo(x0, y0);
                    gear.lineTo(12 + r * Math.cos(a1), 12 + r * Math.sin(a1));
                }
                gear.closePath();
                g.draw(gear);
            }
            case SEARCH -> {
                g.draw(new Ellipse2D.Double(4, 4, 12, 12));
                g.draw(new Line2D.Double(14.5, 14.5, 20, 20));
            }
            case SYNC -> {
                g.draw(new Arc2D.Double(4, 4, 16, 16, 30, 140, Arc2D.OPEN));
                g.draw(new Arc2D.Double(4, 4, 16, 16, 210, 140, Arc2D.OPEN));
                Path2D a = new Path2D.Double();
                a.moveTo(19.5, 3.5);
                a.lineTo(19.2, 8.2);
                a.lineTo(14.6, 7.6);
                g.draw(a);
                Path2D b = new Path2D.Double();
                b.moveTo(4.5, 20.5);
                b.lineTo(4.8, 15.8);
                b.lineTo(9.4, 16.4);
                g.draw(b);
            }
            case FOLDER -> {
                Path2D p = new Path2D.Double();
                p.moveTo(3, 7);
                p.quadTo(3, 5, 5, 5);
                p.lineTo(9.5, 5);
                p.lineTo(11.5, 7.5);
                p.lineTo(19, 7.5);
                p.quadTo(21, 7.5, 21, 9.5);
                p.lineTo(21, 17);
                p.quadTo(21, 19, 19, 19);
                p.lineTo(5, 19);
                p.quadTo(3, 19, 3, 17);
                p.closePath();
                g.draw(p);
            }
            case STAR -> g.fill(star(12, 12.5, 9.5, 4.2));
            case CHECK -> {
                Path2D p = new Path2D.Double();
                p.moveTo(5, 12.5);
                p.lineTo(10, 17.5);
                p.lineTo(19.5, 7);
                g.draw(p);
            }
            case CLOSE, CANCEL -> {
                g.draw(new Line2D.Double(6.5, 6.5, 17.5, 17.5));
                g.draw(new Line2D.Double(17.5, 6.5, 6.5, 17.5));
                if (kind == Kind.CANCEL) g.draw(new Ellipse2D.Double(2.5, 2.5, 19, 19));
            }
            case LINK -> {
                Path2D box = new Path2D.Double();
                box.moveTo(11, 5);
                box.lineTo(6, 5);
                box.quadTo(4, 5, 4, 7);
                box.lineTo(4, 18);
                box.quadTo(4, 20, 6, 20);
                box.lineTo(17, 20);
                box.quadTo(19, 20, 19, 18);
                box.lineTo(19, 13);
                g.draw(box);
                g.draw(new Line2D.Double(11, 13, 20, 4));
                g.draw(new Line2D.Double(14, 4, 20, 4));
                g.draw(new Line2D.Double(20, 4, 20, 10));
            }
            case COPY -> {
                g.draw(new RoundRectangle2D.Double(8.5, 8.5, 12, 12, 4, 4));
                Path2D p = new Path2D.Double();
                p.moveTo(5.5, 15.5);
                p.quadTo(3.5, 15.5, 3.5, 13.5);
                p.lineTo(3.5, 5.5);
                p.quadTo(3.5, 3.5, 5.5, 3.5);
                p.lineTo(13.5, 3.5);
                p.quadTo(15.5, 3.5, 15.5, 5.5);
                g.draw(p);
            }
            case SUN -> {
                g.draw(new Ellipse2D.Double(8, 8, 8, 8));
                for (int i = 0; i < 8; i++) {
                    double a = Math.PI * i / 4;
                    g.draw(new Line2D.Double(12 + 7 * Math.cos(a), 12 + 7 * Math.sin(a),
                            12 + 9.5 * Math.cos(a), 12 + 9.5 * Math.sin(a)));
                }
            }
            case MOON -> {
                Path2D p = new Path2D.Double();
                p.moveTo(19.5, 14.5);
                p.curveTo(16, 18.5, 7.5, 18, 6, 11);
                p.curveTo(5, 6.5, 8, 4, 10.5, 3.5);
                p.curveTo(8.5, 8, 11, 15, 19.5, 14.5);
                p.closePath();
                g.draw(p);
            }
            case INFO -> {
                g.draw(new Ellipse2D.Double(3, 3, 18, 18));
                g.draw(new Line2D.Double(12, 11, 12, 16.5));
                g.fill(new Ellipse2D.Double(10.8, 6.6, 2.4, 2.4));
            }
            case WARNING -> {
                Path2D p = new Path2D.Double();
                p.moveTo(12, 3.5);
                p.lineTo(21.5, 20);
                p.lineTo(2.5, 20);
                p.closePath();
                g.draw(p);
                g.draw(new Line2D.Double(12, 9.5, 12, 14));
                g.fill(new Ellipse2D.Double(10.9, 16, 2.2, 2.2));
            }
            case MUSIC -> {
                g.draw(new Ellipse2D.Double(4, 15, 5.5, 4.5));
                g.draw(new Ellipse2D.Double(14, 13, 5.5, 4.5));
                g.draw(new Line2D.Double(9.5, 17, 9.5, 5.5));
                g.draw(new Line2D.Double(19.5, 15, 19.5, 3.5));
                g.draw(new Line2D.Double(9.5, 5.5, 19.5, 3.5));
            }
            case PLAYLIST -> {
                g.draw(new Line2D.Double(3.5, 6, 15, 6));
                g.draw(new Line2D.Double(3.5, 11, 15, 11));
                g.draw(new Line2D.Double(3.5, 16, 10, 16));
                Path2D play = new Path2D.Double();
                play.moveTo(14, 13.5);
                play.lineTo(20.5, 17);
                play.lineTo(14, 20.5);
                play.closePath();
                g.draw(play);
            }
        }
    }

    static Path2D star(double cx, double cy, double outer, double inner) {
        Path2D p = new Path2D.Double();
        for (int i = 0; i < 10; i++) {
            double r = i % 2 == 0 ? outer : inner;
            double a = -Math.PI / 2 + i * Math.PI / 5;
            double x = cx + r * Math.cos(a);
            double y = cy + r * Math.sin(a);
            if (i == 0) p.moveTo(x, y); else p.lineTo(x, y);
        }
        p.closePath();
        return p;
    }
}
