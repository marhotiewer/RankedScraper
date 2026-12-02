package io.github.marhotiewer.gui;

import javax.swing.BorderFactory;
import javax.swing.DefaultListModel;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JList;
import javax.swing.JPanel;
import javax.swing.JScrollBar;
import javax.swing.JScrollPane;
import javax.swing.ListCellRenderer;
import java.awt.BorderLayout;
import java.awt.CardLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;

import static io.github.marhotiewer.gui.Theme.GAP;
import static io.github.marhotiewer.gui.Theme.MARGIN;
import static io.github.marhotiewer.gui.Theme.px;

/** The session log: syncs, scans, downloads, warnings and errors, newest at the bottom. */
@SuppressWarnings("serial") // Swing components are never serialized here
final class ActivityPage extends Page {

    private final DefaultListModel<ActivityLog.Entry> model = new DefaultListModel<>();
    private final JList<ActivityLog.Entry> list = new JList<>(model);
    private final JScrollPane scroll = new JScrollPane(list);
    private final CardLayout cards = new CardLayout();
    private final JPanel body = Widgets.transparent(cards);

    ActivityPage(Ctx ctx) {
        super(ctx);
        list.setCellRenderer(new EntryRenderer());
        list.setFixedCellHeight(px(30));
        list.setOpaque(false);
        list.setFocusable(false);
        scroll.setBorder(BorderFactory.createEmptyBorder());
        scroll.setOpaque(false);
        scroll.getViewport().setOpaque(false);

        body.add(scroll, "list");
        body.add(Widgets.emptyState(Icons.Kind.ACTIVITY, "Nothing happened yet",
                "Syncs, scans, downloads and any problems are logged here while the app runs."), "empty");

        JButton copy = Widgets.flat("Copy all", Icons.of(Icons.Kind.COPY, 14),
                () -> SongActions.copy(ctx, ctx.log().asText(), "The activity log"));
        JButton clear = Widgets.flat("Clear", null, () -> ctx.log().clear());
        JComponent card = Widgets.card("Log", Widgets.row(GAP, copy, clear), body);

        JPanel content = Widgets.transparent(new BorderLayout());
        content.setBorder(Theme.pad(4, MARGIN, MARGIN, MARGIN));
        content.add(card, BorderLayout.CENTER);
        add(content, BorderLayout.CENTER);

        for (ActivityLog.Entry e : ctx.log().entries()) model.addElement(e);
        ctx.log().onEntry(this::append);
        ctx.log().onClear(() -> {
            model.clear();
            cards.show(body, "empty");
        });
        cards.show(body, model.isEmpty() ? "empty" : "list");
    }

    @Override
    String title() {
        return "Activity";
    }

    @Override
    String subtitle() {
        return "What happened this session";
    }

    private void append(ActivityLog.Entry e) {
        JScrollBar bar = scroll.getVerticalScrollBar();
        boolean atBottom = bar.getValue() + bar.getVisibleAmount() >= bar.getMaximum() - px(GAP);
        model.addElement(e);
        if (model.size() > 5000) model.remove(0);
        cards.show(body, "list");
        if (atBottom) list.ensureIndexIsVisible(model.size() - 1); // follow, unless you scrolled up
    }

    private static final class EntryRenderer extends JComponent implements ListCellRenderer<ActivityLog.Entry> {
        private ActivityLog.Entry entry;

        @Override
        public Component getListCellRendererComponent(JList<? extends ActivityLog.Entry> list, ActivityLog.Entry value,
                                                      int index, boolean selected, boolean focus) {
            entry = value;
            setToolTipText(value.text());
            return this;
        }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = Theme.smooth((Graphics2D) g.create());
            Color c = switch (entry.level()) {
                case INFO -> Theme.dim();
                case SUCCESS -> Theme.SUCCESS;
                case WARNING -> Theme.WARNING;
                case ERROR -> Theme.DANGER;
            };
            g2.setFont(Theme.font(Font.PLAIN, -1));
            FontMetrics fm = g2.getFontMetrics();
            int y = (getHeight() - fm.getHeight()) / 2 + fm.getAscent();
            String time = entry.time().toString();
            g2.setColor(Theme.dim());
            g2.drawString(time, px(4), y);
            int x = px(4) + fm.stringWidth("00:00:00") + px(14);
            int dot = px(8);
            g2.setColor(c);
            g2.fillOval(x, (getHeight() - dot) / 2, dot, dot);
            x += dot + px(12);
            g2.setColor(entry.level() == ActivityLog.Level.INFO ? Theme.text() : Theme.isDark() ? c : Theme.mix(c, Color.BLACK, 0.25));
            g2.drawString(Theme.ellipsize(entry.text(), fm, getWidth() - x - px(4)), x, y);
            g2.dispose();
        }
    }
}
