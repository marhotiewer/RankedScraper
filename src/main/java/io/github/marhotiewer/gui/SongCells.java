package io.github.marhotiewer.gui;

import io.github.marhotiewer.RankedDifficulty;
import io.github.marhotiewer.RankedSong;

import javax.swing.JComponent;
import javax.swing.JTable;
import javax.swing.table.TableCellRenderer;
import java.awt.Color;
import java.awt.Component;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.util.Collection;
import java.util.function.Function;

import static io.github.marhotiewer.gui.Theme.px;

/** Table cells shared by the song tables of Browse and Playlists, so both look the same. */
@SuppressWarnings("serial") // Swing components are never serialized here
final class SongCells {

    private SongCells() {
    }

    /** Base renderer: paints the selection like the LaF, with our own content on top. */
    abstract static class PaintedCell extends JComponent implements TableCellRenderer {
        protected Object value;
        protected boolean selected;
        protected JTable table;
        protected int row;

        @Override
        public Component getTableCellRendererComponent(JTable t, Object v, boolean isSelected, boolean focus, int row, int col) {
            table = t;
            value = v;
            selected = isSelected;
            this.row = row;
            return this;
        }

        @Override
        protected final void paintComponent(Graphics g) {
            Graphics2D g2 = Theme.smooth((Graphics2D) g.create());
            if (selected) {
                g2.setColor(table.getSelectionBackground());
                g2.fillRect(0, 0, getWidth(), getHeight());
            }
            paintCell(g2);
            g2.dispose();
        }

        protected Color fg() {
            return selected ? table.getSelectionForeground() : Theme.text();
        }

        protected Color dimFg() {
            return selected ? Theme.withAlpha(table.getSelectionForeground(), 190) : Theme.dim();
        }

        abstract void paintCell(Graphics2D g);
    }

    /** Song name (and sub name) in bold, the artist below. The value is a {@link RankedSong}. */
    static final class SongRenderer extends PaintedCell {
        @Override
        void paintCell(Graphics2D g) {
            RankedSong s = (RankedSong) value;
            int x = px(4);
            int w = getWidth() - x - px(8);
            g.setFont(Theme.font(Font.BOLD, 0));
            FontMetrics fm = g.getFontMetrics();
            int lineH = fm.getHeight();
            g.setFont(Theme.font(Font.PLAIN, -1));
            int line2H = g.getFontMetrics().getHeight();
            int top = (getHeight() - lineH - line2H) / 2;

            g.setFont(Theme.font(Font.BOLD, 0));
            g.setColor(fg());
            String name = s.displayName() + (s.subName().isEmpty() ? "" : " " + s.subName());
            g.drawString(Theme.ellipsize(name, fm, w), x, top + fm.getAscent());
            g.setFont(Theme.font(Font.PLAIN, -1));
            fm = g.getFontMetrics();
            g.setColor(dimFg());
            String second = !s.artist().isEmpty() ? s.artist() : !s.mapper().isEmpty() ? "Mapped by " + s.mapper() : "–";
            g.drawString(Theme.ellipsize(second, fm, w), x, top + lineH + fm.getAscent());
        }
    }

    /** One colored chip per difficulty, E N H X X+; the ones the value has are lit. */
    static final class DifficultyRenderer extends PaintedCell {
        private final Function<Object, Collection<String>> names;

        /** @param names the difficulty names ({@link RankedDifficulty#ORDER}) to light up for a cell value */
        DifficultyRenderer(Function<Object, Collection<String>> names) {
            this.names = names;
        }

        @Override
        void paintCell(Graphics2D g) {
            Collection<String> lit = names.apply(value);
            g.setFont(Theme.font(Font.BOLD, -3));
            FontMetrics fm = g.getFontMetrics();
            int h = px(20);
            int y = (getHeight() - h) / 2;
            int x = px(4);
            for (String d : RankedDifficulty.ORDER) {
                String label = switch (d) {
                    case "Easy" -> "E";
                    case "Normal" -> "N";
                    case "Hard" -> "H";
                    case "Expert" -> "X";
                    default -> "X+";
                };
                int w = Math.max(h, fm.stringWidth(label) + px(10));
                if (x + w > getWidth()) break;
                Color c = Theme.difficulty(d);
                if (lit.contains(d)) {
                    g.setColor(Theme.withAlpha(c, Theme.isDark() ? 60 : 45));
                    g.fillRoundRect(x, y, w, h, px(8), px(8));
                    g.setColor(Theme.isDark() ? c : Theme.mix(c, Color.BLACK, 0.3));
                } else {
                    g.setColor(Theme.withAlpha(dimFg(), 60));
                }
                Theme.drawCentered(g, label, x, y, w, h);
                x += w + px(4);
            }
        }
    }

    /** The download status as a colored pill. The value is an {@link AppState.Status}. */
    static final class StatusRenderer extends PaintedCell {
        @Override
        void paintCell(Graphics2D g) {
            AppState.Status st = (AppState.Status) value;
            Color c = Theme.status(st);
            Font f = Theme.font(Font.BOLD, -2);
            int w = Widgets.Pill.width(st.label, getFontMetrics(f));
            int h = px(22);
            Widgets.Pill.paint(g, st.label, c, px(4), (getHeight() - h) / 2, Math.min(w, getWidth() - px(8)), h, f);
        }
    }
}
