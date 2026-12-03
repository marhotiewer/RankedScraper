package io.github.marhotiewer.gui;

import io.github.marhotiewer.RankedSong;
import io.github.marhotiewer.SongBatchDownloader;
import io.github.marhotiewer.TransferMonitor;

import javax.swing.BorderFactory;
import javax.swing.DefaultListModel;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JToggleButton;
import javax.swing.ListCellRenderer;
import javax.swing.Timer;
import java.awt.BorderLayout;
import java.awt.CardLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.GridLayout;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;

import static io.github.marhotiewer.gui.Theme.GAP;
import static io.github.marhotiewer.gui.Theme.MARGIN;
import static io.github.marhotiewer.gui.Theme.SECTION;
import static io.github.marhotiewer.gui.Theme.px;

/** The download queue: live speed and progress per map while downloading, and the history after. */
@SuppressWarnings("serial") // Swing components are never serialized here
final class DownloadsPage extends Page {

    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm");

    // live
    private final JLabel speed = Widgets.number("–");
    private final JLabel progressText = Widgets.dim(" ");
    private final JLabel etaText = Widgets.dim(" ");
    private final Widgets.Meter overall = new Widgets.Meter(Theme::accent);
    private final JPanel transfers = Widgets.transparent(new GridLayout(0, 1, 0, px(6)));
    private final List<TransferRow> rows = new ArrayList<>();
    private final CardLayout nowCards = new CardLayout();
    private final JPanel nowBody = Widgets.transparent(nowCards);
    private final JButton idleDownload;
    private final JButton cancel;

    // history
    private final DefaultListModel<AppState.DownloadRecord> historyModel = new DefaultListModel<>();
    private final JList<AppState.DownloadRecord> history = new JList<>(historyModel);
    private final JToggleButton problemsOnly = new JToggleButton("Problems only");
    private final JButton retry;
    private final JButton clear;
    private final JLabel historyCount = Widgets.dim("");
    private JPanel historyBody; // list or empty state

    private final Timer poll = new Timer(250, e -> pollTransfers());
    private long lastBytes;
    private long lastNanos;
    private double smoothedSpeed;

    DownloadsPage(Ctx ctx) {
        super(ctx);

        cancel = Widgets.button("Cancel", Icons.of(Icons.Kind.CANCEL, 16), () -> ctx.controller().cancel());
        idleDownload = Widgets.primary("Download missing", Icons.of(Icons.Kind.DOWNLOAD, 16, Color.WHITE),
                () -> ctx.controller().downloadMissing());
        idleDownload.setToolTipText("Download every missing map that matches your download settings");
        retry = Widgets.button("Retry failed", Icons.of(Icons.Kind.SYNC, 16), () -> ctx.controller().retryFailed());
        clear = Widgets.flat("Clear", null, () -> ctx.state().clearHistory());

        JPanel content = Widgets.transparent(new BorderLayout(0, px(SECTION)));
        content.setBorder(Theme.pad(4, MARGIN, MARGIN, MARGIN));
        content.add(nowCard(), BorderLayout.NORTH);
        content.add(historyCard(), BorderLayout.CENTER);
        add(content, BorderLayout.CENTER);

        ctx.state().addListener(change -> {
            switch (change) {
                case DOWNLOADS -> {
                    refreshHistory();
                    refreshNow();
                }
                case JOB, STATUS, LIBRARY, SONGS -> refreshNow();
                default -> { }
            }
        });
        ctx.covers().addListener(() -> {
            history.repaint();
            transfers.repaint();
        });
        refreshHistory();
        refreshNow();
    }

    @Override
    String title() {
        return "Downloads";
    }

    @Override
    String subtitle() {
        return "Live progress and everything downloaded this session";
    }

    // ---------------------------------------------------------------- now

    private JComponent nowCard() {
        JPanel stats = Widgets.transparent(new BorderLayout(px(SECTION), 0));
        JPanel left = Widgets.column(2, speed, Widgets.small("download speed"));
        JPanel middle = Widgets.column(2, progressText, etaText);
        stats.add(left, BorderLayout.WEST);
        stats.add(middle, BorderLayout.CENTER);
        stats.add(Widgets.centered(cancel), BorderLayout.EAST);
        progressText.setFont(Theme.font(Font.BOLD, 1));

        JPanel active = Widgets.transparent(new BorderLayout(0, px(SECTION)));
        active.add(Widgets.column(GAP + 4, stats, overall), BorderLayout.NORTH);
        active.add(transfers, BorderLayout.CENTER);

        JLabel idleTitle = Widgets.heading("No downloads running");
        JLabel idleText = Widgets.dim("Start one here, from the Overview, or pick maps in Browse or Playlists.");
        JPanel idle = Widgets.transparent(new BorderLayout(px(SECTION), 0));
        idle.add(Widgets.column(4, idleTitle, idleText), BorderLayout.CENTER);
        idle.add(Widgets.row(GAP, retry, idleDownload), BorderLayout.EAST);

        nowBody.add(active, "active");
        nowBody.add(idle, "idle");
        Widgets.Card card = new Widgets.Card(new BorderLayout());
        card.add(nowBody, BorderLayout.CENTER);
        return card;
    }

    private void refreshNow() {
        AppState.Batch batch = ctx.state().batch();
        if (batch == null) {
            poll.stop();
            nowCards.show(nowBody, "idle");
            boolean known = ctx.state().hasSongs() && ctx.state().libraryScanned(); // else nothing to compare yet
            int missing = known ? ctx.state().missing(ctx.settings().downloadFilter()).size() : 0;
            idleDownload.setText(!known ? "Download missing" : missing == 0 ? "Nothing missing"
                    : "Download " + Format.count(missing) + " missing");
            idleDownload.setEnabled(missing > 0 && !ctx.state().busy());
            Widgets.restylePrimary(idleDownload);
            int failed = ctx.state().failed().size();
            retry.setText(failed == 0 ? "Retry failed" : "Retry " + Format.count(failed) + " failed");
            retry.setVisible(failed > 0);
            retry.setEnabled(!ctx.state().busy());
        } else {
            nowCards.show(nowBody, "active");
            if (!poll.isRunning()) {
                lastBytes = 0;
                lastNanos = batch.startNanos();
                smoothedSpeed = 0;
                poll.start();
            }
            pollTransfers();
        }
    }

    private void pollTransfers() {
        AppState.Batch batch = ctx.state().batch();
        if (batch == null) return;
        TransferMonitor monitor = batch.monitor();

        long now = System.nanoTime();
        long bytes = monitor.totalBytes();
        double dt = (now - lastNanos) / 1e9;
        if (dt > 0.05) {
            double instant = (bytes - lastBytes) / dt;
            smoothedSpeed = smoothedSpeed == 0 ? instant : smoothedSpeed * 0.75 + instant * 0.25;
            lastBytes = bytes;
            lastNanos = now;
        }
        speed.setText(Format.bytes((long) smoothedSpeed) + "/s");

        int done = ctx.state().batchDone();
        int total = batch.total();
        overall.setFraction(total == 0 ? 0 : (double) done / total);
        progressText.setText(Format.count(done) + " of " + Format.plural(total, "map", "maps") + " · " + Format.bytes(bytes));
        double elapsed = (now - batch.startNanos()) / 1e9;
        if (done > 0 && elapsed > 2) {
            long eta = Math.round(elapsed / done * (total - done));
            etaText.setText("About " + Format.eta(eta) + " left");
        } else {
            etaText.setText("Estimating time left…");
        }
        cancel.setEnabled(ctx.controller().busy());

        List<TransferMonitor.Transfer> active = monitor.active();
        while (rows.size() < SongBatchDownloader.MAX_PARALLEL) rows.add(new TransferRow());
        transfers.removeAll();
        for (int i = 0; i < active.size() && i < rows.size(); i++) {
            TransferRow row = rows.get(i);
            row.set(ctx.state().song(active.get(i).hash()), active.get(i));
            transfers.add(row);
        }
        transfers.revalidate();
        transfers.repaint();
    }

    /** One download in progress: cover, name, bytes and a meter. */
    private final class TransferRow extends JComponent {
        private RankedSong song;
        private TransferMonitor.Transfer transfer;

        TransferRow() {
            setPreferredSize(new Dimension(px(400), px(44)));
        }

        void set(RankedSong s, TransferMonitor.Transfer t) {
            song = s;
            transfer = t;
        }

        @Override
        protected void paintComponent(Graphics g) {
            if (transfer == null) return;
            Graphics2D g2 = Theme.smooth((Graphics2D) g.create());
            int h = getHeight();
            int cover = h - px(4);
            String seed = song != null ? song.hash() : transfer.hash();
            Widgets.paintCover(g2, song != null ? ctx.covers().thumbnail(song) : null, seed, 0, px(2), cover, px(8));

            int x = cover + px(12);
            int w = getWidth() - x;
            g2.setFont(Theme.font(Font.BOLD, -1));
            FontMetrics fm = g2.getFontMetrics();
            String bytes = transfer.total() > 0
                    ? Format.bytes(transfer.received()) + " / " + Format.bytes(transfer.total())
                    : transfer.received() == 0 ? "Connecting…" : Format.bytes(transfer.received());
            g2.setFont(Theme.font(Font.PLAIN, -2));
            int bytesW = g2.getFontMetrics().stringWidth(bytes);
            g2.setFont(Theme.font(Font.BOLD, -1));
            g2.setColor(Theme.text());
            String name = song != null ? song.displayName() + " · " + song.artist() : transfer.hash();
            g2.drawString(Theme.ellipsize(name, fm, w - bytesW - px(16)), x, px(4) + fm.getAscent());

            g2.setFont(Theme.font(Font.PLAIN, -2));
            g2.setColor(Theme.dim());
            g2.drawString(bytes, getWidth() - bytesW, px(4) + fm.getAscent());

            int barH = px(6);
            int barY = h - barH - px(6);
            g2.setColor(Theme.track());
            g2.fillRoundRect(x, barY, w, barH, barH, barH);
            double f = transfer.fraction();
            g2.setColor(Theme.accent());
            if (f >= 0) {
                int fw = (int) Math.round(w * f);
                if (fw > 0) g2.fillRoundRect(x, barY, Math.max(fw, barH), barH, barH, barH);
            } else { // size unknown: a moving segment
                int seg = w / 4;
                int pos = (int) ((System.nanoTime() / 4_000_000L) % (w + seg)) - seg;
                g2.setClip(x, barY, w, barH);
                g2.fillRoundRect(x + pos, barY, seg, barH, barH, barH);
            }
            g2.dispose();
        }
    }

    // ---------------------------------------------------------------- history

    private JComponent historyCard() {
        history.setCellRenderer(new HistoryRenderer());
        history.setFixedCellHeight(px(52));
        history.setOpaque(false);
        history.setFocusable(false);
        history.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                if (e.getClickCount() != 2) return;
                int i = history.locationToIndex(e.getPoint());
                if (i < 0 || !history.getCellBounds(i, i).contains(e.getPoint())) return;
                RankedSong song = historyModel.get(i).song();
                if (ctx.state().song(song.hash()) != null) ctx.frame().showDetails(song); // details are for ranked maps
            }
        });
        problemsOnly.setFocusable(false);
        problemsOnly.addActionListener(e -> refreshHistory());

        JScrollPane scroll = new JScrollPane(history);
        scroll.setBorder(BorderFactory.createEmptyBorder());
        scroll.setOpaque(false);
        scroll.getViewport().setOpaque(false);

        JPanel empty = Widgets.emptyState(Icons.Kind.DOWNLOAD, "Nothing downloaded yet",
                "Maps you download appear here, with any problems and the reason.");
        JPanel body = Widgets.transparent(new CardLayout());
        body.add(scroll, "list");
        body.add(empty, "empty");
        historyBody = body;

        JPanel right = Widgets.row(GAP, historyCount, problemsOnly, clear);
        return Widgets.card("History", right, body);
    }

    private void refreshHistory() {
        List<AppState.DownloadRecord> all = ctx.state().history();
        historyModel.clear();
        int problems = 0;
        for (int i = all.size() - 1; i >= 0; i--) { // newest first
            AppState.DownloadRecord r = all.get(i);
            boolean problem = r.outcome() != AppState.Status.INSTALLED;
            if (problem) problems++;
            if (!problemsOnly.isSelected() || problem) historyModel.addElement(r);
        }
        historyCount.setText(all.isEmpty() ? "" : Format.count(all.size() - problems) + " downloaded"
                + (problems > 0 ? " · " + Format.plural(problems, "problem", "problems") : ""));
        clear.setEnabled(!all.isEmpty());
        ((CardLayout) historyBody.getLayout()).show(historyBody, historyModel.isEmpty() ? "empty" : "list");
    }

    private final class HistoryRenderer extends JComponent implements ListCellRenderer<AppState.DownloadRecord> {
        private AppState.DownloadRecord record;

        @Override
        public Component getListCellRendererComponent(JList<? extends AppState.DownloadRecord> list,
                                                      AppState.DownloadRecord value, int index, boolean selected, boolean focus) {
            record = value;
            setToolTipText(value.error());
            return this;
        }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = Theme.smooth((Graphics2D) g.create());
            RankedSong s = record.song();
            int h = getHeight();
            int cover = h - px(12);
            Widgets.paintCover(g2, ctx.covers().thumbnail(s), s.hash(), px(4), px(6), cover, px(8));

            AppState.Status st = record.outcome();
            Color c = st == AppState.Status.INSTALLED ? Theme.SUCCESS : st == AppState.Status.NOT_FOUND ? Theme.WARNING : Theme.DANGER;
            String label = st == AppState.Status.INSTALLED ? "Downloaded" : st.label;
            Font pillFont = Theme.font(Font.BOLD, -2);
            int pillW = Widgets.Pill.width(label, getFontMetrics(pillFont));
            String time = TIME.format(LocalTime.ofInstant(record.at(), ZoneId.systemDefault()));
            g2.setFont(Theme.font(Font.PLAIN, -2));
            int timeW = g2.getFontMetrics().stringWidth(time);
            int right = getWidth() - px(8);
            g2.setColor(Theme.dim());
            g2.drawString(time, right - timeW, (h + g2.getFontMetrics().getAscent()) / 2 - 1);
            int pillH = px(22);
            Widgets.Pill.paint(g2, label, c, right - timeW - px(12) - pillW, (h - pillH) / 2, pillW, pillH, pillFont);

            int x = px(4) + cover + px(12);
            int w = right - timeW - px(24) - pillW - x;
            g2.setFont(Theme.font(Font.BOLD, -1));
            FontMetrics fm = g2.getFontMetrics();
            int top = (h - fm.getHeight() * 2) / 2;
            g2.setColor(Theme.text());
            g2.drawString(Theme.ellipsize(s.displayName(), fm, w), x, top + fm.getAscent());
            g2.setFont(Theme.font(Font.PLAIN, -2));
            FontMetrics fm2 = g2.getFontMetrics();
            g2.setColor(st == AppState.Status.INSTALLED ? Theme.dim() : c);
            String sub = st == AppState.Status.INSTALLED
                    ? (record.folder() != null && record.folder().getFileName() != null ? record.folder().getFileName().toString() : s.artist())
                    : record.error() == null ? "" : record.error();
            g2.drawString(Theme.ellipsize(sub, fm2, w), x, top + fm.getHeight() + fm2.getAscent());
            g2.dispose();
        }
    }
}
