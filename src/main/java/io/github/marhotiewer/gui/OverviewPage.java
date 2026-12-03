package io.github.marhotiewer.gui;

import io.github.marhotiewer.Platform;
import io.github.marhotiewer.PlayerProfile;
import io.github.marhotiewer.RankedSong;
import io.github.marhotiewer.SongFilter;
import io.github.marhotiewer.SongLibrary;

import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;
import javax.swing.Timer;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.GridLayout;
import java.awt.Insets;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.Comparator;
import java.util.List;

import static io.github.marhotiewer.gui.Theme.GAP;
import static io.github.marhotiewer.gui.Theme.SECTION;
import static io.github.marhotiewer.gui.Theme.px;

/**
 * The dashboard: how much of the ranked pool you have, per platform, by star rating, the health
 * of your songs folder and the newest ranked maps.
 */
@SuppressWarnings("serial") // Swing components are never serialized here
final class OverviewPage extends Page {

    private static final int STAR_BUCKETS = 15; // 0-1 ... 13-14, 14+

    // hero
    private final Widgets.Ring ring = new Widgets.Ring(168);
    private final JLabel heroTitle = Widgets.title("");
    private final JLabel heroText = Widgets.dim("");
    private final JButton heroPrimary;
    private final JButton heroSecondary;

    // platforms
    private final PlatformCard scoreSaber;
    private final PlatformCard beatLeader;

    // library
    private final JLabel libraryCount = Widgets.number("–");
    private final JLabel libraryText = Widgets.dim(" ");
    private final JLabel libraryWarnings = Widgets.dim(" ");
    private final JButton libraryDetails;

    private final StarChart chart = new StarChart();
    private final JPanel recent = Widgets.transparent(new GridLayout(1, 0, px(SECTION - 4), 0));

    private final Timer refresh = new Timer(120, e -> rebuild());

    OverviewPage(Ctx ctx) {
        super(ctx);
        refresh.setRepeats(false);
        scoreSaber = new PlatformCard(Platform.SCORESABER, () -> ctx.frame().showPage(SettingsPage.class));
        beatLeader = new PlatformCard(Platform.BEATLEADER, () -> ctx.frame().showPage(SettingsPage.class));

        heroPrimary = Widgets.primary("Download missing", Icons.of(Icons.Kind.DOWNLOAD, 16, Color.WHITE),
                this::primaryAction);
        heroSecondary = Widgets.button("Sync now", Icons.of(Icons.Kind.SYNC, 16), () -> ctx.controller().sync());
        libraryDetails = Widgets.flat("Details", null, this::showLibraryProblems);

        ColumnsLayout columns = new ColumnsLayout(3, px(SECTION));
        JPanel grid = new Widgets.WidthTrackingPanel(columns);
        grid.setBorder(Theme.pad(4, Theme.MARGIN, Theme.MARGIN, Theme.MARGIN));
        columns.row(grid, 2, hero(), 1, libraryCard());
        columns.row(grid, 1, scoreSaber, 1, beatLeader, 1, legendCard());
        columns.row(grid, 3, Widgets.card("Ranked maps by star rating", chartLegend(), chart));
        columns.row(grid, 3, Widgets.card("Recently ranked", null, recent));

        add(Widgets.scroll(grid), BorderLayout.CENTER);

        ctx.state().addListener(change -> {
            // at most one rebuild per 120 ms: restarting the timer instead would postpone it for as
            // long as progress keeps arriving (e.g. during a scan)
            if (!refresh.isRunning()) refresh.start();
            if (change == AppState.Change.JOB) updateHeroButtons(); // enable or disable at once
        });
        ctx.covers().addListener(recent::repaint);
        rebuild();
    }

    @Override
    String title() {
        return "Overview";
    }

    @Override
    String subtitle() {
        return "Your progress through the ranked pool";
    }

    @Override
    void shown() {
        rebuild(); // "synced 5 minutes ago" stays current
    }

    // ---------------------------------------------------------------- sections

    private JComponent hero() {
        JPanel text = Widgets.column(GAP, heroTitle, heroText, Widgets.row(GAP, heroPrimary, heroSecondary));
        heroText.setFont(Theme.font(Font.PLAIN, 1));
        JPanel textColumn = Widgets.transparent(new GridBagLayout());
        GridBagConstraints c = new GridBagConstraints();
        c.anchor = GridBagConstraints.WEST;
        c.weightx = 1;
        c.fill = GridBagConstraints.HORIZONTAL;
        textColumn.add(text, c);

        Widgets.Card card = new Widgets.Card(new BorderLayout(px(28), 0));
        card.setBorder(Theme.pad(22, 22, 22, 22));
        card.add(ring, BorderLayout.WEST);
        card.add(textColumn, BorderLayout.CENTER);
        return card;
    }

    private JComponent libraryCard() {
        JPanel body = Widgets.column(4, libraryCount, libraryText, Widgets.row(GAP, libraryWarnings, libraryDetails));
        JPanel wrap = Widgets.transparent(new BorderLayout());
        wrap.add(body, BorderLayout.NORTH);
        JButton change = Widgets.flat("Change", Icons.of(Icons.Kind.FOLDER, 14), () -> ctx.frame().chooseSongsFolder());
        return Widgets.card("Songs folder", change, wrap);
    }

    private JComponent legendCard() {
        JLabel both = Widgets.number("–");
        JLabel text = Widgets.dim(" ");
        JPanel body = Widgets.column(4, both, text);
        JPanel wrap = Widgets.transparent(new BorderLayout());
        wrap.add(body, BorderLayout.NORTH);
        ctx.state().addListener(change -> {
            if (change != AppState.Change.SONGS && change != AppState.Change.LIBRARY && change != AppState.Change.STATUS) return;
            List<RankedSong> songs = ctx.state().songs().stream().filter(RankedSong::isRankedOnBoth).toList();
            int have = ctx.state().installedCount(songs);
            double hardest = songs.stream().mapToDouble(RankedSong::maxStars).max().orElse(0);
            both.setText(songs.isEmpty() ? "–" : Format.count(have) + " / " + Format.count(songs.size()));
            text.setText(songs.isEmpty() ? " " : Format.count(songs.size() - have) + " missing · hardest " + Format.stars(hardest) + " ★");
        });
        return Widgets.card("Ranked on both", null, wrap);
    }

    private JComponent chartLegend() {
        return Widgets.row(SECTION, legend("Installed", Theme::accent), legend("Missing", Theme::track));
    }

    private static JComponent legend(String text, java.util.function.Supplier<Color> color) {
        JLabel l = Widgets.small(text);
        l.setIcon(new javax.swing.Icon() {
            @Override
            public void paintIcon(java.awt.Component c, Graphics g, int x, int y) {
                Graphics2D g2 = Theme.smooth((Graphics2D) g.create());
                g2.setColor(color.get());
                g2.fillRoundRect(x, y, px(10), px(10), px(4), px(4));
                g2.dispose();
            }

            @Override
            public int getIconWidth() {
                return px(10);
            }

            @Override
            public int getIconHeight() {
                return px(10);
            }
        });
        l.setIconTextGap(px(6));
        return l;
    }

    // ---------------------------------------------------------------- refresh

    private void rebuild() {
        AppState s = ctx.state();
        List<RankedSong> songs = s.songs();
        int total = songs.size();
        int have = s.installedCount(songs);
        SongFilter downloadFilter = ctx.settings().downloadFilter();
        int missingWanted = s.missing(downloadFilter).size();

        if (!s.hasSongs()) {
            ring.set(0, "–", "no list yet");
            heroTitle.setText("Welcome to RankedScraper");
            heroText.setText("<html>Sync the ScoreSaber and BeatLeader ranked lists to see what you're missing.</html>");
        } else if (s.songsDir() == null) {
            ring.set(0, "–", "no folder");
            heroTitle.setText(Format.count(total) + " ranked maps");
            heroText.setText("<html>Choose your songs folder to see which ones you already have.</html>");
        } else if (!s.libraryScanned() && s.busy()) {
            ring.set(0, "…", "scanning");
            heroTitle.setText(Format.count(total) + " ranked maps");
            heroText.setText("<html>Checking which ones are in your songs folder…</html>");
        } else if (!s.libraryScanned()) {
            ring.set(0, "–", "not scanned");
            heroTitle.setText(Format.count(total) + " ranked maps");
            heroText.setText("<html>Your songs folder has not been scanned yet. See Activity if a scan failed.</html>");
        } else {
            double fraction = total == 0 ? 0 : (double) have / total;
            ring.set(fraction, Format.percent(fraction), "of the pool");
            heroTitle.setText(Format.count(have) + " of " + Format.count(total) + " ranked maps");
            String wanted = missingWanted == 0 ? "Nothing left to download"
                    : Format.plural(missingWanted, "map", "maps") + " to download"
                    + (downloadFilter.equals(SongFilter.ALL) ? "" : " (with your download settings)");
            heroText.setText("<html>" + wanted + " · synced " + Format.ago(s.fetchedAt()) + "</html>");
        }
        updateHeroButtons();

        scoreSaber.update(s);
        beatLeader.update(s);

        if (s.songsDir() == null) {
            libraryCount.setText("No folder");
            libraryText.setText("Choose your songs folder to get started");
        } else {
            libraryCount.setText(s.libraryScanned() ? Format.plural(s.librarySize(), "song", "songs")
                    : s.busy() ? "Scanning…" : "Not scanned");
            int other = s.librarySize() - have;
            libraryText.setText(s.libraryScanned()
                    ? Format.count(have) + " ranked · " + Format.count(Math.max(0, other)) + " other"
                    : s.songsDir().getFileName() == null ? s.songsDir().toString() : s.songsDir().getFileName().toString());
            libraryText.setToolTipText(s.songsDir().toString());
        }
        int problems = s.unreadable().size() + s.duplicates().size();
        libraryWarnings.setIcon(problems > 0 ? Icons.of(Icons.Kind.WARNING, 14, Theme.WARNING) : null);
        libraryWarnings.setText(problems == 0 ? (s.libraryScanned() ? "No problems found" : " ")
                : joinNonEmpty(s.unreadable().isEmpty() ? "" : Format.plural(s.unreadable().size(), "unreadable folder", "unreadable folders"),
                s.duplicates().isEmpty() ? "" : Format.plural(s.duplicates().size(), "duplicate", "duplicates")));
        libraryDetails.setVisible(problems > 0);

        chart.update(songs, s);
        rebuildRecent(songs);
        revalidate();
        repaint();
    }

    private void updateHeroButtons() {
        AppState s = ctx.state();
        boolean busy = s.busy();
        int missing = s.hasSongs() ? s.missing(ctx.settings().downloadFilter()).size() : 0;
        if (!s.hasSongs()) {
            heroPrimary.setText("Sync ranked lists");
            heroPrimary.setIcon(Icons.of(Icons.Kind.SYNC, 16, Color.WHITE));
            heroSecondary.setVisible(false);
        } else if (s.songsDir() == null) {
            heroPrimary.setText("Choose songs folder");
            heroPrimary.setIcon(Icons.of(Icons.Kind.FOLDER, 16, Color.WHITE));
            heroSecondary.setVisible(true);
        } else if (!s.libraryScanned() && !busy) {
            heroPrimary.setText("Scan folder");
            heroPrimary.setIcon(Icons.of(Icons.Kind.SEARCH, 16, Color.WHITE));
            heroSecondary.setVisible(true);
        } else {
            heroPrimary.setText(missing == 0 ? "Up to date" : "Download " + Format.count(missing) + " missing");
            heroPrimary.setIcon(Icons.of(missing == 0 ? Icons.Kind.CHECK : Icons.Kind.DOWNLOAD, 16, Color.WHITE));
            heroSecondary.setVisible(true);
        }
        heroPrimary.setEnabled(!busy && (!s.hasSongs() || s.songsDir() == null || !s.libraryScanned() || missing > 0));
        heroSecondary.setEnabled(!busy);
        Widgets.restylePrimary(heroPrimary);
    }

    private void primaryAction() {
        AppState s = ctx.state();
        if (!s.hasSongs()) ctx.controller().sync();
        else if (s.songsDir() == null) ctx.frame().chooseSongsFolder();
        else if (!s.libraryScanned()) ctx.controller().scan();
        else ctx.controller().downloadMissing();
    }

    private void rebuildRecent(List<RankedSong> songs) {
        recent.removeAll();
        List<RankedSong> newest = songs.stream().filter(x -> x.rankedAt() > 0)
                .sorted(Comparator.comparingLong(RankedSong::rankedAt).reversed().thenComparing(RankedSong::hash))
                .limit(6).toList();
        if (newest.isEmpty()) {
            recent.setLayout(new BorderLayout());
            recent.add(Widgets.dim("Sync to see the newest ranked maps."), BorderLayout.CENTER);
        } else {
            recent.setLayout(new GridLayout(1, 6, px(SECTION - 4), 0));
            for (RankedSong song : newest) recent.add(new SongTile(song));
            for (int i = newest.size(); i < 6; i++) recent.add(Widgets.transparent(null));
        }
    }

    private void showLibraryProblems() {
        StringBuilder sb = new StringBuilder();
        for (SongLibrary.UnreadableFolder f : ctx.state().unreadable()) {
            sb.append("Unreadable: ").append(f.folder().getFileName()).append("\n    ").append(f.reason()).append("\n");
        }
        for (SongLibrary.DuplicateFolder d : ctx.state().duplicates()) {
            sb.append("Duplicate: ").append(d.folder().getFileName()).append("\n    same song as ")
              .append(d.original().getFileName()).append("\n");
        }
        JTextArea area = new JTextArea(sb.toString(), 16, 70);
        area.setEditable(false);
        area.setCaretPosition(0);
        area.setBorder(Theme.pad(GAP));
        javax.swing.JOptionPane.showMessageDialog(ctx.frame(), new JScrollPane(area), "Songs folder problems",
                javax.swing.JOptionPane.WARNING_MESSAGE);
    }

    private static String joinNonEmpty(String a, String b) {
        if (a.isEmpty()) return b;
        if (b.isEmpty()) return a;
        return a + " · " + b;
    }

    // ---------------------------------------------------------------- layout

    /**
     * Rows of cards on an exact column grid: every column is equally wide (the last takes the
     * leftover pixel), cards spanning several columns include the gaps between them, and each row
     * is as tall as its tallest card. Unlike GridBagLayout it never shifts the grid to centre
     * rounding leftovers, so the edges line up with the rest of the window to the pixel.
     */
    private static final class ColumnsLayout implements java.awt.LayoutManager {
        private final int columns;
        private final int gap;
        private final java.util.List<java.util.List<Object[]>> rows = new java.util.ArrayList<>(); // {component, span}

        ColumnsLayout(int columns, int gap) {
            this.columns = columns;
            this.gap = gap;
        }

        /** Adds a row: span, component, span, component, ... (spans add up to the column count). */
        void row(JPanel parent, Object... spanAndComponent) {
            java.util.List<Object[]> row = new java.util.ArrayList<>();
            for (int i = 0; i < spanAndComponent.length; i += 2) {
                JComponent c = (JComponent) spanAndComponent[i + 1];
                row.add(new Object[]{c, spanAndComponent[i]});
                parent.add(c);
            }
            rows.add(row);
        }

        @Override
        public void addLayoutComponent(String name, java.awt.Component comp) {
        }

        @Override
        public void removeLayoutComponent(java.awt.Component comp) {
        }

        @Override
        public Dimension preferredLayoutSize(java.awt.Container parent) {
            Insets in = parent.getInsets();
            int h = 0;
            int w = 0;
            for (java.util.List<Object[]> row : rows) {
                int rowH = 0;
                int rowW = 0;
                for (Object[] cell : row) {
                    Dimension d = ((JComponent) cell[0]).getPreferredSize();
                    rowH = Math.max(rowH, d.height);
                    rowW += d.width;
                }
                h += rowH;
                w = Math.max(w, rowW + gap * (row.size() - 1));
            }
            h += gap * Math.max(0, rows.size() - 1);
            return new Dimension(Math.min(w, px(600)) + in.left + in.right, h + in.top + in.bottom);
        }

        @Override
        public Dimension minimumLayoutSize(java.awt.Container parent) {
            return preferredLayoutSize(parent);
        }

        @Override
        public void layoutContainer(java.awt.Container parent) {
            Insets in = parent.getInsets();
            int width = parent.getWidth() - in.left - in.right;
            int colW = (width - gap * (columns - 1)) / columns;
            int y = in.top;
            for (java.util.List<Object[]> row : rows) {
                int rowH = 0;
                for (Object[] cell : row) rowH = Math.max(rowH, ((JComponent) cell[0]).getPreferredSize().height);
                int col = 0;
                for (Object[] cell : row) {
                    int span = (Integer) cell[1];
                    int x = in.left + col * (colW + gap);
                    col += span;
                    // the cell ending at the last column takes any leftover pixels, so the right edge is exact
                    int right = col == columns ? in.left + width : in.left + col * (colW + gap) - gap;
                    ((JComponent) cell[0]).setBounds(x, y, right - x, rowH);
                }
                y += rowH + gap;
            }
        }
    }

    // ---------------------------------------------------------------- components

    /** Installed / ranked on one platform, with a meter in the platform's color. */
    private static final class PlatformCard extends Widgets.Card {
        private final Platform platform;
        private final JLabel count = Widgets.number("–");
        private final JLabel text = Widgets.dim(" ");
        private final JLabel rank = Widgets.dim("");
        private final JLabel plays = Widgets.dim(" ");
        private final JLabel scores = new JLabel(" ") {
            @Override
            public Color getForeground() {
                return linkMode ? Theme.accent() : Theme.dim(); // the link is accented, your stats are secondary text
            }
        };
        private final Widgets.Meter meter;
        private boolean linkMode;

        /** @param openSettings shows where to link an account */
        PlatformCard(Platform platform, Runnable openSettings) {
            this.platform = platform;
            meter = new Widgets.Meter(() -> Theme.platform(platform));
            JLabel name = Widgets.heading(platform.displayName());
            name.setIcon(new DotIcon(Theme.platform(platform)));
            name.setIconTextGap(px(8));
            JPanel head = Widgets.transparent(new BorderLayout(px(GAP), 0));
            head.add(name, BorderLayout.WEST);
            head.add(rank, BorderLayout.EAST);
            add(head, BorderLayout.NORTH);
            add(Widgets.column(6, count, meter, text, scores, plays), BorderLayout.CENTER);
            // without an account the last line links to Settings; a label, so it stays aligned with the text above
            scores.addMouseListener(new MouseAdapter() {
                @Override
                public void mouseClicked(MouseEvent e) {
                    if (linkMode) openSettings.run();
                }
            });
        }

        void update(AppState s) {
            List<RankedSong> songs = s.songs().stream().filter(x -> x.isRankedOn(platform)).toList();
            PlayerProfile profile = s.profile(platform);
            rank.setText(profile == null || profile.rank() <= 0 ? ""
                    : "#" + Format.count(profile.rank()) + (profile.countryRank() > 0 ? "  ·  #" + Format.count(profile.countryRank())
                    + " " + profile.country() : ""));
            linkMode = profile == null;
            if (profile == null) {
                scores.setText("Link your account to see your scores →");
                plays.setText(" ");
                scores.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            } else {
                int plays = s.scores().count(platform);
                int fc = s.scores().fullCombos(platform);
                scores.setText(Format.count(Math.round(profile.pp())) + " pp  ·  " + Format.accuracy(profile.averageRankedAccuracy())
                        + " average accuracy");
                this.plays.setText(Format.plural(plays, "ranked play", "ranked plays") + "  ·  " + Format.plural(fc, "full combo", "full combos"));
                scores.setCursor(Cursor.getDefaultCursor());
            }
            if (songs.isEmpty()) {
                count.setText("–");
                text.setText(" ");
                meter.setFraction(0);
                return;
            }
            int have = s.installedCount(songs);
            count.setText(Format.count(have) + " / " + Format.count(songs.size()));
            meter.setFraction((double) have / songs.size());
            double hardest = songs.stream().mapToDouble(x -> x.maxStars(platform)).max().orElse(0);
            text.setText(Format.count(songs.size() - have) + " missing · hardest " + Format.stars(hardest) + " ★");
        }
    }

    /** A filled circle icon. */
    private record DotIcon(Color color) implements javax.swing.Icon {
        @Override
        public void paintIcon(java.awt.Component c, Graphics g, int x, int y) {
            Graphics2D g2 = Theme.smooth((Graphics2D) g.create());
            g2.setColor(color);
            g2.fillOval(x, y, getIconWidth(), getIconHeight());
            g2.dispose();
        }

        @Override
        public int getIconWidth() {
            return px(10);
        }

        @Override
        public int getIconHeight() {
            return px(10);
        }
    }

    /** Stacked bars per star bucket: installed (accent) and missing (track). Hover shows the numbers. */
    private static final class StarChart extends javax.swing.JComponent {
        private final int[] installed = new int[STAR_BUCKETS];
        private final int[] missing = new int[STAR_BUCKETS];

        StarChart() {
            setPreferredSize(new Dimension(px(600), px(190)));
            setToolTipText("");
        }

        void update(List<RankedSong> songs, AppState s) {
            java.util.Arrays.fill(installed, 0);
            java.util.Arrays.fill(missing, 0);
            for (RankedSong song : songs) {
                int b = Math.min(STAR_BUCKETS - 1, (int) Math.floor(song.maxStars()));
                if (s.isInstalled(song)) installed[b]++; else missing[b]++;
            }
            repaint();
        }

        private static String label(int bucket) {
            return bucket == STAR_BUCKETS - 1 ? bucket + "+" : String.valueOf(bucket);
        }

        private int bucketAt(int x) {
            int plotX = px(36);
            int w = getWidth() - plotX;
            if (x < plotX || w <= 0) return -1;
            return Math.min(STAR_BUCKETS - 1, (x - plotX) * STAR_BUCKETS / w);
        }

        @Override
        public String getToolTipText(MouseEvent e) {
            int b = bucketAt(e.getX());
            if (b < 0) return null;
            String range = b == STAR_BUCKETS - 1 ? b + "★ and up" : b + "–" + (b + 1) + "★";
            return "<html><b>" + range + "</b><br>" + Format.count(installed[b]) + " installed · "
                    + Format.count(missing[b]) + " missing</html>";
        }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = Theme.smooth((Graphics2D) g.create());
            int max = 1;
            for (int i = 0; i < STAR_BUCKETS; i++) max = Math.max(max, installed[i] + missing[i]);
            max = niceCeiling(max);

            g2.setFont(Theme.font(Font.PLAIN, -2));
            FontMetrics fm = g2.getFontMetrics();
            int plotX = px(36);
            int plotTop = px(6);
            int plotBottom = getHeight() - fm.getHeight() - px(6);
            int plotH = plotBottom - plotTop;
            int plotW = getWidth() - plotX;

            // gridlines with labels
            for (int i = 0; i <= 4; i++) {
                int y = plotBottom - plotH * i / 4;
                g2.setColor(Theme.withAlpha(Theme.border(), 160));
                g2.drawLine(plotX, y, getWidth(), y);
                g2.setColor(Theme.dim());
                String t = Format.count((long) max * i / 4);
                g2.drawString(t, plotX - px(8) - fm.stringWidth(t), y + fm.getAscent() / 2 - 1);
            }

            double slot = (double) plotW / STAR_BUCKETS;
            int barW = (int) Math.max(px(4), slot * 0.62);
            int radius = Math.min(px(6), barW / 2);
            for (int i = 0; i < STAR_BUCKETS; i++) {
                int x = (int) (plotX + slot * i + (slot - barW) / 2);
                int totalH = (int) Math.round((double) (installed[i] + missing[i]) * plotH / max);
                int haveH = (int) Math.round((double) installed[i] * plotH / max);
                if (totalH > 0) {
                    g2.setColor(Theme.track());
                    g2.fillRoundRect(x, plotBottom - totalH, barW, totalH, radius * 2, radius * 2);
                }
                if (haveH > 0) {
                    g2.setColor(Theme.accent());
                    g2.fillRoundRect(x, plotBottom - haveH, barW, haveH, radius * 2, radius * 2);
                    if (haveH < totalH && haveH > radius) g2.fillRect(x, plotBottom - haveH, barW, radius); // flat join
                }
                g2.setColor(Theme.dim());
                String l = label(i);
                g2.drawString(l, x + (barW - fm.stringWidth(l)) / 2, getHeight() - px(2) - fm.getDescent());
            }
            g2.dispose();
        }

        private static int niceCeiling(int v) {
            int[] steps = {4, 8, 20, 40, 80, 100, 200, 400, 800, 1000, 2000, 4000};
            for (int s : steps) if (v <= s) return s;
            return (v + 999) / 1000 * 1000;
        }
    }

    /** A newest-ranked map: cover, name, date and status; click for details. */
    private final class SongTile extends javax.swing.JComponent {
        private final RankedSong song;
        private boolean hover;

        SongTile(RankedSong song) {
            this.song = song;
            setPreferredSize(new Dimension(px(120), px(176)));
            setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            setToolTipText(song.displayName() + " — " + song.artist());
            addMouseListener(new MouseAdapter() {
                @Override
                public void mouseClicked(MouseEvent e) {
                    ctx.frame().showDetails(song);
                }

                @Override
                public void mouseEntered(MouseEvent e) {
                    hover = true;
                    repaint();
                }

                @Override
                public void mouseExited(MouseEvent e) {
                    hover = false;
                    repaint();
                }
            });
        }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = Theme.smooth((Graphics2D) g.create());
            int w = getWidth();
            int size = Math.min(w, px(120));
            int x = (w - size) / 2;
            if (hover) {
                g2.setColor(Theme.cardHover());
                g2.fillRoundRect(0, 0, w, getHeight(), px(14), px(14));
            }
            int inset = px(6);
            int cover = size - 2 * inset;
            Widgets.paintCover(g2, ctx.covers().thumbnail(song), song.hash(), x + inset, inset, cover, px(12));

            AppState.Status status = ctx.state().status(song);
            if (status == AppState.Status.INSTALLED) {
                int d = px(20);
                int cx = x + inset + cover - d - px(6);
                int cy = inset + px(6);
                g2.setColor(Theme.SUCCESS);
                g2.fillOval(cx, cy, d, d);
                Icons.of(Icons.Kind.CHECK, 14, Color.WHITE).paintIcon(this, g2, cx + px(3), cy + px(3));
            }

            int ty = inset + cover + px(8);
            g2.setFont(Theme.font(Font.BOLD, -1));
            FontMetrics fm = g2.getFontMetrics();
            g2.setColor(Theme.text());
            g2.drawString(Theme.ellipsize(song.displayName(), fm, cover), x + inset, ty + fm.getAscent());
            ty += fm.getHeight();
            g2.setFont(Theme.font(Font.PLAIN, -2));
            fm = g2.getFontMetrics();
            g2.setColor(Theme.dim());
            g2.drawString(Theme.ellipsize(Format.date(song.rankedAt()), fm, cover), x + inset, ty + fm.getAscent());
            g2.dispose();
        }
    }
}
