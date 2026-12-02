package io.github.marhotiewer.gui;

import io.github.marhotiewer.CsvExporter;
import io.github.marhotiewer.Platform;
import io.github.marhotiewer.PlaylistWriter;
import io.github.marhotiewer.RankedDifficulty;
import io.github.marhotiewer.RankedSong;
import io.github.marhotiewer.PlayerScore;
import io.github.marhotiewer.ScoreBook;
import io.github.marhotiewer.SongFilter;

import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import com.formdev.flatlaf.util.SystemFileChooser;
import javax.swing.JLabel;
import javax.swing.JMenuItem;
import javax.swing.JPanel;
import javax.swing.JPopupMenu;
import javax.swing.JScrollPane;
import javax.swing.JSpinner;
import javax.swing.JTable;
import javax.swing.JTextField;
import javax.swing.ListSelectionModel;
import javax.swing.RowSorter;
import javax.swing.SortOrder;
import javax.swing.SpinnerNumberModel;
import javax.swing.SwingConstants;
import javax.swing.Timer;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.table.AbstractTableModel;
import javax.swing.table.DefaultTableCellRenderer;
import javax.swing.table.TableCellRenderer;
import javax.swing.table.TableColumn;
import javax.swing.table.TableRowSorter;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static io.github.marhotiewer.gui.Theme.GAP;
import static io.github.marhotiewer.gui.Theme.MARGIN;
import static io.github.marhotiewer.gui.Theme.px;

/**
 * Every ranked map in one table: search, filter by status, platform and stars, sort by any
 * column, and download, export or inspect the selection.
 */
@SuppressWarnings("serial") // Swing components are never serialized here
final class BrowsePage extends Page {

    /** Which songs the status buttons show. */
    private enum StatusFilter { ALL, MISSING, INSTALLED, PROBLEMS }

    private static final String[] COLUMNS = {"", "Song", "Mapper", "SS ★", "BL ★", "Difficulties", "BPM", "Length", "Ranked",
            "Status", "Your acc", "Your PP"};
    private static final int COVER = 0, SONG = 1, MAPPER = 2, SS = 3, BL = 4, DIFFS = 5, BPM = 6, LENGTH = 7, RANKED = 8,
            STATUS = 9, ACC = 10, PP = 11;

    private final SongModel model = new SongModel();
    private final JTable table = new JTable(model) {
        /** Fill the width, unless even the columns' minimum widths do not fit: then scroll sideways. */
        @Override
        public boolean getScrollableTracksViewportWidth() {
            int minimum = 0;
            for (int i = 0; i < getColumnModel().getColumnCount(); i++) minimum += getColumnModel().getColumn(i).getMinWidth();
            return getParent() == null || getParent().getWidth() >= minimum;
        }

        @Override
        protected void paintComponent(Graphics g) {
            super.paintComponent(g);
            if (getRowCount() > 0) return;
            Graphics2D g2 = Theme.smooth((Graphics2D) g.create());
            g2.setFont(Theme.font(Font.PLAIN, 1));
            g2.setColor(Theme.dim());
            String text = ctx.state().hasSongs() ? "No maps match these filters" : "No ranked list yet: press Sync to fill this list";
            Theme.drawCentered(g2, text, 0, 0, getWidth(), Math.max(getHeight(), getParent().getHeight()));
            g2.dispose();
        }
    };
    private final TableRowSorter<SongModel> sorter = new TableRowSorter<>(model);

    private final JTextField search = new JTextField();
    private final JComboBox<SongFilter.Scope> scope = new JComboBox<>(SongFilter.Scope.values());
    private final JSpinner minStars = new JSpinner(new SpinnerNumberModel(0.0, 0.0, Settings.NO_MAX_STARS, 0.5));
    private final JSpinner maxStars = new JSpinner(new SpinnerNumberModel(Settings.NO_MAX_STARS, 0.0, Settings.NO_MAX_STARS, 0.5));
    private Widgets.Segmented statusSegments;
    private StatusFilter statusFilter = StatusFilter.ALL;

    // your scores (the second filter row and two columns, shown while an account is linked)
    private ScoreBook.PlayFilter playFilter = ScoreBook.PlayFilter.ANY;
    private double accLimit = 1; // 1 = no limit
    private final JPanel scoresBar = Widgets.transparent(new BorderLayout(px(Theme.SECTION), 0));
    private Widgets.Segmented playSegments;
    private final JSpinner accSpinner = new JSpinner(new SpinnerNumberModel(100.0, 0.0, 100.0, 1.0));
    private final JLabel scoresSummary = Widgets.dim("");
    private TableColumn accColumn;
    private TableColumn ppColumn;

    private final JLabel countLabel = Widgets.dim("");
    private final JButton downloadSelected;
    private final JButton downloadShown;
    private final JButton export;

    private final Timer refilter = new Timer(150, e -> applyFilter());
    private final Timer repaintRows = new Timer(200, e -> {
        // an update of row 0 on an empty model would make the row sorter throw
        if (model.getRowCount() > 0) model.fireTableRowsUpdated(0, model.getRowCount() - 1);
    });

    BrowsePage(Ctx ctx) {
        super(ctx);
        refilter.setRepeats(false);
        repaintRows.setRepeats(false);

        downloadSelected = Widgets.button("Download selected", Icons.of(Icons.Kind.DOWNLOAD, 16), this::downloadSelection);
        downloadShown = Widgets.primary("Download shown", Icons.of(Icons.Kind.DOWNLOAD, 16, Color.WHITE), this::downloadShownMissing);
        export = Widgets.button("Export", Icons.of(Icons.Kind.PLAYLIST, 16), this::showExportMenu);

        setupTable();
        JPanel top = Widgets.transparent(new BorderLayout(0, px(GAP + 2)));
        top.add(filterBar(), BorderLayout.NORTH);
        top.add(scoresBar(), BorderLayout.SOUTH);
        JScrollPane tableScroll = new JScrollPane(table);
        tableScroll.setBorder(BorderFactory.createEmptyBorder());
        tableScroll.getViewport().setBackground(Theme.card());

        Widgets.Card tableCard = new Widgets.Card(new BorderLayout()) {
            @Override
            public void updateUI() {
                super.updateUI();
                if (tableScroll != null) tableScroll.getViewport().setBackground(Theme.card());
            }
        };
        tableCard.setBorder(Theme.pad(6, 6, 6, 6));
        tableCard.add(tableScroll, BorderLayout.CENTER);

        JPanel bottom = Widgets.transparent(new BorderLayout(px(GAP), 0));
        bottom.add(countLabel, BorderLayout.WEST);
        bottom.add(Widgets.row(GAP, export, downloadSelected, downloadShown), BorderLayout.EAST);

        JPanel content = Widgets.transparent(new BorderLayout(0, px(Theme.SECTION - 4)));
        content.setBorder(Theme.pad(4, MARGIN, MARGIN - 4, MARGIN));
        content.add(top, BorderLayout.NORTH);
        content.add(tableCard, BorderLayout.CENTER);
        content.add(bottom, BorderLayout.SOUTH);
        add(content, BorderLayout.CENTER);

        ctx.state().addListener(change -> {
            switch (change) {
                case SONGS, LIBRARY -> applyFilter();
                case SCORES -> {
                    updateScoreColumns();
                    scoresBar.setVisible(ctx.state().hasAccounts());
                    applyFilter();
                }
                case STATUS -> {
                    if (!repaintRows.isRunning()) repaintRows.start(); // throttled: at most every 200 ms
                    updateButtons();
                }
                case JOB -> updateButtons();
                default -> { }
            }
        });
        ctx.covers().addListener(table::repaint);
        applyFilter();
    }

    @Override
    String title() {
        return "Browse";
    }

    @Override
    String subtitle() {
        return "Every ranked map on ScoreSaber and BeatLeader";
    }

    @Override
    void shown() {
        table.requestFocusInWindow();
    }

    // ---------------------------------------------------------------- filter bar

    private JPanel filterBar() {
        search.putClientProperty("JTextField.placeholderText", "Search songs, artists, mappers, keys…");
        search.putClientProperty("JTextField.leadingIcon", Icons.of(Icons.Kind.SEARCH, 16));
        search.putClientProperty("JTextField.showClearButton", true);
        search.getDocument().addDocumentListener(new DocumentListener() {
            @Override public void insertUpdate(DocumentEvent e) { refilter.restart(); }
            @Override public void removeUpdate(DocumentEvent e) { refilter.restart(); }
            @Override public void changedUpdate(DocumentEvent e) { refilter.restart(); }
        });

        // status filter as one segmented control
        statusSegments = new Widgets.Segmented(new String[]{"All", "Missing", "Installed", "Problems"}, 0, 0, i -> {
            statusFilter = StatusFilter.values()[i];
            applyFilter();
        });

        scope.addActionListener(e -> applyFilter());
        scope.setFocusable(false);
        for (JSpinner sp : new JSpinner[]{minStars, maxStars}) {
            sp.addChangeListener(e -> refilter.restart());
            ((JSpinner.DefaultEditor) sp.getEditor()).getTextField().setColumns(3);
        }
        maxStars.setToolTipText("20 means no upper limit");
        JButton reset = Widgets.button("Reset", null, this::resetFilters); // bordered, so its edge lines up with the table

        JPanel stars = Widgets.row(6, Widgets.dim("★"), minStars, Widgets.dim("to"), maxStars);
        JPanel right = Widgets.row(GAP, statusSegments, scope, stars, reset);

        JPanel bar = Widgets.transparent(new BorderLayout(px(Theme.SECTION), 0));
        bar.add(search, BorderLayout.CENTER);
        bar.add(right, BorderLayout.EAST);
        return bar;
    }

    // ---------------------------------------------------------------- your scores

    /** The second filter row, about your own scores; shown while an account is linked. */
    private JPanel scoresBar() {
        ScoreBook.PlayFilter[] filters = ScoreBook.PlayFilter.values();
        String[] labels = java.util.Arrays.stream(filters).map(Object::toString).toArray(String[]::new);
        playSegments = new Widgets.Segmented(labels, 0, 0, i -> {
            playFilter = filters[i];
            applyFilter();
        });
        ((JSpinner.DefaultEditor) accSpinner.getEditor()).getTextField().setColumns(3);
        accSpinner.setMaximumSize(accSpinner.getPreferredSize());
        accSpinner.setToolTipText("Only maps with a played difficulty below this accuracy (100 = no limit)");
        accSpinner.addChangeListener(e -> {
            double v = ((Number) accSpinner.getValue()).doubleValue();
            accLimit = v >= 100 ? 1 : v / 100;
            refilter.restart();
        });
        JPanel left = Widgets.row(GAP, playSegments, Widgets.dim("Accuracy below"), accSpinner, Widgets.dim("%"));
        scoresBar.add(left, BorderLayout.WEST);
        scoresBar.add(scoresSummary, BorderLayout.EAST);
        scoresBar.setVisible(ctx.state().hasAccounts());
        return scoresBar;
    }

    /** Shows the score columns (before Status) while an account is linked. */
    private void updateScoreColumns() {
        javax.swing.table.TableColumnModel cm = table.getColumnModel();
        boolean shown = false;
        for (int i = 0; i < cm.getColumnCount(); i++) if (cm.getColumn(i) == accColumn) shown = true;
        if (ctx.state().hasAccounts() && !shown) {
            cm.addColumn(accColumn);
            cm.addColumn(ppColumn);
            int status = table.convertColumnIndexToView(STATUS);
            cm.moveColumn(cm.getColumnCount() - 2, status);
            cm.moveColumn(cm.getColumnCount() - 1, status + 1);
        } else if (!ctx.state().hasAccounts() && shown) {
            cm.removeColumn(accColumn);
            cm.removeColumn(ppColumn);
            List<? extends RowSorter.SortKey> keys = sorter.getSortKeys();
            if (!keys.isEmpty() && (keys.getFirst().getColumn() == ACC || keys.getFirst().getColumn() == PP)) {
                sorter.setSortKeys(List.of(new RowSorter.SortKey(RANKED, SortOrder.DESCENDING)));
            }
            playSegments.setSelected(0);
            playFilter = ScoreBook.PlayFilter.ANY;
            accSpinner.setValue(100.0);
            accLimit = 1;
        }
    }

    private void updateScoresSummary() {
        ScoreBook book = ctx.state().scores();
        if (book.isEmpty()) {
            scoresSummary.setText("");
            return;
        }
        int played = 0;
        int notFc = 0;
        for (RankedSong s : ctx.state().songs()) {
            ScoreBook.SongStats st = book.stats(s);
            if (st.isPlayed()) played++;
            if (st.notFullCombo() > 0) notFc++;
        }
        scoresSummary.setText(Format.count(played) + " played  ·  " + Format.count(notFc) + " not full combo");
    }

    private void resetFilters() {
        search.setText("");
        scope.setSelectedItem(SongFilter.Scope.ANY);
        minStars.setValue(0.0);
        maxStars.setValue(Settings.NO_MAX_STARS);
        statusSegments.setSelected(0);
        playSegments.setSelected(0);
        playFilter = ScoreBook.PlayFilter.ANY;
        accSpinner.setValue(100.0);
        accLimit = 1;
        statusFilter = StatusFilter.ALL;
        applyFilter();
    }

    private SongFilter currentFilter() {
        double min = ((Number) minStars.getValue()).doubleValue();
        double max = ((Number) maxStars.getValue()).doubleValue();
        return new SongFilter(search.getText(), (SongFilter.Scope) scope.getSelectedItem(), min,
                max >= Settings.NO_MAX_STARS ? Double.POSITIVE_INFINITY : max);
    }

    private boolean matchesStatus(RankedSong s) {
        AppState.Status st = ctx.state().status(s);
        return switch (statusFilter) {
            case ALL -> true;
            case MISSING -> st != AppState.Status.INSTALLED;
            case INSTALLED -> st == AppState.Status.INSTALLED;
            case PROBLEMS -> st == AppState.Status.FAILED || st == AppState.Status.NOT_FOUND;
        };
    }

    private void applyFilter() {
        Set<String> selected = new HashSet<>();
        for (RankedSong s : selection()) selected.add(s.hash());

        SongFilter filter = currentFilter();
        ScoreBook scores = ctx.state().scores();
        List<RankedSong> rows = new ArrayList<>();
        for (RankedSong s : ctx.state().songs()) {
            if (filter.test(s) && matchesStatus(s) && scores.matches(s, playFilter, accLimit)) rows.add(s);
        }
        model.setRows(rows);
        updateScoresSummary();

        // keep the selection where possible
        ListSelectionModel sel = table.getSelectionModel();
        sel.setValueIsAdjusting(true);
        for (int view = 0; view < table.getRowCount(); view++) {
            if (selected.contains(model.rows.get(table.convertRowIndexToModel(view)).hash())) {
                sel.addSelectionInterval(view, view);
            }
        }
        sel.setValueIsAdjusting(false);

        int total = ctx.state().songs().size();
        countLabel.setText(total == 0 ? "No ranked list yet"
                : rows.size() == total ? "Showing all " + Format.plural(total, "map", "maps")
                : "Showing " + Format.count(rows.size()) + " of " + Format.plural(total, "map", "maps"));
        updateButtons();
    }

    // ---------------------------------------------------------------- table

    private void setupTable() {
        table.setRowSorter(sorter);
        sorter.setSortKeys(List.of(new RowSorter.SortKey(RANKED, SortOrder.DESCENDING)));
        sorter.setSortable(COVER, false);
        sorter.setComparator(SONG, Comparator.comparing((RankedSong s) -> s.displayName().toLowerCase(java.util.Locale.ROOT)));
        sorter.setComparator(DIFFS, Comparator.comparingInt((RankedSong s) ->
                s.difficultyNames().stream().mapToInt(RankedDifficulty::rank).max().orElse(-1))
                .thenComparingInt(s -> s.difficultyNames().size()));
        sorter.setComparator(MAPPER, String.CASE_INSENSITIVE_ORDER);
        sorter.setSortsOnUpdates(false);

        table.setRowHeight(px(56));
        table.setShowGrid(false);
        table.setIntercellSpacing(new java.awt.Dimension(0, 0));
        table.setFillsViewportHeight(true);
        table.setSelectionMode(ListSelectionModel.MULTIPLE_INTERVAL_SELECTION);
        table.putClientProperty("JTable.showHorizontalLines", false);
        table.getTableHeader().setReorderingAllowed(false);
        table.getSelectionModel().addListSelectionListener(e -> {
            if (!e.getValueIsAdjusting()) updateButtons();
        });

        int[] widths = {64, 300, 150, 70, 70, 150, 56, 64, 124, 130, 112, 74};
        // never narrower than their content or header (the widest date, all five difficulty chips, an accuracy
        // with its FC tag), while all of them together still fit the default 1280-pixel window with
        // the score columns shown; the Song and Mapper columns give way first
        int[] minimum = {64, 116, 64, 60, 60, 128, 40, 62, 104, 96, 96, 66};
        for (int i = 0; i < widths.length; i++) {
            TableColumn col = table.getColumnModel().getColumn(i);
            col.setPreferredWidth(px(widths[i]));
            col.setMinWidth(px(minimum[i]));
            if (i == COVER) {
                col.setMinWidth(px(widths[i]));
                col.setMaxWidth(px(widths[i]));
            }
        }
        // the Ranked column fits the widest date in this locale's format and the actual font
        java.awt.FontMetrics dateMetrics = table.getFontMetrics(table.getFont());
        int widestDate = 0;
        for (int month = 1; month <= 12; month++) {
            long t = java.time.LocalDate.of(2026, month, 28).atStartOfDay(java.time.ZoneId.systemDefault()).toEpochSecond();
            widestDate = Math.max(widestDate, dateMetrics.stringWidth(Format.date(t)));
        }
        TableColumn ranked = table.getColumnModel().getColumn(RANKED);
        ranked.setMinWidth(Math.max(ranked.getMinWidth(), widestDate + px(16)));
        ranked.setPreferredWidth(Math.max(ranked.getPreferredWidth(), ranked.getMinWidth()));

        // headers left aligned like the cells (asks the LaF's renderer each time, so theme switches keep working)
        TableCellRenderer leading = (t, v, sel, focus, row, col) -> {
            Component c = t.getTableHeader().getDefaultRenderer().getTableCellRendererComponent(t, v, sel, focus, row, col);
            if (c instanceof JLabel l) l.setHorizontalAlignment(SwingConstants.LEADING);
            return c;
        };
        for (int i = 0; i < COLUMNS.length; i++) table.getColumnModel().getColumn(i).setHeaderRenderer(leading);
        table.getColumnModel().getColumn(COVER).setCellRenderer(new CoverRenderer());
        table.getColumnModel().getColumn(SONG).setCellRenderer(new SongRenderer());
        table.getColumnModel().getColumn(SS).setCellRenderer(new StarsRenderer(Platform.SCORESABER));
        table.getColumnModel().getColumn(BL).setCellRenderer(new StarsRenderer(Platform.BEATLEADER));
        table.getColumnModel().getColumn(DIFFS).setCellRenderer(new DifficultyRenderer());
        table.getColumnModel().getColumn(STATUS).setCellRenderer(new StatusRenderer());
        table.getColumnModel().getColumn(ACC).setCellRenderer(new ScoreRenderer(true));
        table.getColumnModel().getColumn(PP).setCellRenderer(new ScoreRenderer(false));
        accColumn = table.getColumnModel().getColumn(ACC);
        ppColumn = table.getColumnModel().getColumn(PP);
        table.getColumnModel().removeColumn(accColumn); // shown while an account is linked
        table.getColumnModel().removeColumn(ppColumn);
        DefaultTableCellRenderer dim = new DimRenderer();
        for (int c : new int[]{MAPPER, BPM, LENGTH, RANKED}) table.getColumnModel().getColumn(c).setCellRenderer(dim);

        table.addMouseListener(new MouseAdapter() {
            @Override
            public void mousePressed(MouseEvent e) {
                maybeMenu(e);
            }

            @Override
            public void mouseReleased(MouseEvent e) {
                maybeMenu(e);
            }

            @Override
            public void mouseClicked(MouseEvent e) {
                if (javax.swing.SwingUtilities.isLeftMouseButton(e) && e.getClickCount() == 2) {
                    int row = table.rowAtPoint(e.getPoint());
                    if (row >= 0) ctx.frame().showDetails(model.rows.get(table.convertRowIndexToModel(row)));
                }
            }
        });
    }

    /** The selected songs, in view order. */
    private List<RankedSong> selection() {
        List<RankedSong> list = new ArrayList<>();
        for (int view : table.getSelectedRows()) {
            int m = table.convertRowIndexToModel(view);
            if (m >= 0 && m < model.rows.size()) list.add(model.rows.get(m));
        }
        return list;
    }

    private List<RankedSong> shownMissing() {
        List<RankedSong> list = new ArrayList<>();
        for (int view = 0; view < table.getRowCount(); view++) {
            RankedSong s = model.rows.get(table.convertRowIndexToModel(view));
            AppState.Status st = ctx.state().status(s);
            if (st == AppState.Status.MISSING || st == AppState.Status.FAILED) list.add(s);
        }
        return list;
    }

    private void updateButtons() {
        boolean idle = !ctx.state().busy();
        boolean folder = ctx.state().songsDir() != null && ctx.state().libraryScanned();
        long selectedMissing = selection().stream().filter(s -> !ctx.state().isInstalled(s)).count();
        int shown = shownMissing().size();
        downloadSelected.setText(selectedMissing == 0 ? "Download selected" : "Download " + Format.count(selectedMissing) + " selected");
        downloadSelected.setEnabled(idle && folder && selectedMissing > 0);
        downloadShown.setText(shown == 0 ? "Nothing to download" : "Download " + Format.count(shown) + " shown");
        downloadShown.setEnabled(idle && folder && shown > 0);
        Widgets.restylePrimary(downloadShown);
        export.setEnabled(model.getRowCount() > 0);
    }

    private void downloadSelection() {
        ctx.controller().download(selection());
    }

    private void downloadShownMissing() {
        ctx.controller().download(shownMissing());
    }

    // ---------------------------------------------------------------- menus

    private void maybeMenu(MouseEvent e) {
        if (!e.isPopupTrigger()) return;
        int row = table.rowAtPoint(e.getPoint());
        if (row < 0) return;
        if (!table.isRowSelected(row)) table.setRowSelectionInterval(row, row);
        List<RankedSong> sel = selection();
        if (sel.isEmpty()) return;
        RankedSong first = sel.getFirst();

        JPopupMenu menu = new JPopupMenu();
        if (sel.size() == 1) {
            menu.add(item("Details", Icons.Kind.INFO, () -> ctx.frame().showDetails(first)));
            Path folder = ctx.state().folderOf(first);
            if (folder != null) menu.add(item(SongActions.isMac() ? "Show in Finder" : "Open folder", Icons.Kind.FOLDER,
                    () -> SongActions.openFolder(ctx, folder)));
            menu.addSeparator();
        }
        long missing = sel.stream().filter(s -> !ctx.state().isInstalled(s)).count();
        if (missing > 0) {
            JMenuItem d = item(missing == 1 ? "Download" : "Download " + missing + " maps", Icons.Kind.DOWNLOAD, this::downloadSelection);
            d.setEnabled(!ctx.state().busy() && ctx.state().songsDir() != null);
            menu.add(d);
        }
        menu.add(item(sel.size() == 1 ? "Save as playlist…" : "Save " + sel.size() + " as playlist…", Icons.Kind.PLAYLIST,
                () -> exportPlaylist(sel, sel.size() == 1 ? first.displayName() : "Selection")));
        menu.addSeparator();
        if (sel.size() == 1) {
            if (!first.key().isEmpty()) menu.add(item("Copy !bsr " + first.key(), Icons.Kind.COPY, () -> SongActions.copy(ctx, first.bsrCommand(), "Request command")));
            menu.add(item("Copy hash", Icons.Kind.COPY, () -> SongActions.copy(ctx, first.hash(), "Hash")));
            menu.addSeparator();
            for (SongActions.Link link : SongActions.links(first)) {
                menu.add(item("Open on " + link.site(), Icons.Kind.LINK, () -> SongActions.browse(ctx, link.url())));
            }
        } else {
            menu.add(item("Copy " + sel.size() + " hashes", Icons.Kind.COPY, () -> SongActions.copy(ctx,
                    String.join("\n", sel.stream().map(RankedSong::hash).toList()), sel.size() + " hashes")));
        }
        menu.show(table, e.getX(), e.getY());
    }

    private static JMenuItem item(String text, Icons.Kind icon, Runnable action) {
        JMenuItem item = new JMenuItem(text, Icons.of(icon, 16));
        item.addActionListener(e -> action.run());
        return item;
    }

    private void showExportMenu() {
        List<RankedSong> shown = new ArrayList<>();
        for (int view = 0; view < table.getRowCount(); view++) shown.add(model.rows.get(table.convertRowIndexToModel(view)));
        JPopupMenu menu = new JPopupMenu();
        menu.add(item("Playlist of " + Format.plural(shown.size(), "shown map", "shown maps") + " (.bplist)…",
                Icons.Kind.PLAYLIST, () -> exportPlaylist(shown, "Ranked")));
        menu.add(item("Spreadsheet of " + Format.plural(shown.size(), "shown map", "shown maps") + " (.csv)…",
                Icons.Kind.BROWSE, () -> exportCsv(shown)));
        menu.show(export, 0, export.getHeight());
    }

    private void exportPlaylist(List<RankedSong> songs, String title) {
        Path dir = ctx.controller().playlistsDir();
        File file = chooseFile("Save playlist", dir, safeName(title) + ".bplist", "Beat Saber playlist", "bplist");
        if (file == null) return;
        SongFilter f = currentFilter();
        Set<Platform> platforms = switch (f.scope()) {
            case SCORESABER, SCORESABER_ONLY -> EnumSet.of(Platform.SCORESABER);
            case BEATLEADER, BEATLEADER_ONLY -> EnumSet.of(Platform.BEATLEADER);
            default -> EnumSet.allOf(Platform.class);
        };
        try {
            PlaylistWriter.write(file.toPath(), title, "Made with RankedScraper.", songs, platforms);
            ctx.log().success("Saved a playlist of " + Format.plural(songs.size(), "map", "maps") + " to " + file);
            ctx.frame().toast(Toast.Kind.SUCCESS, "Playlist saved", file.getName() + " · " + Format.plural(songs.size(), "map", "maps"));
        } catch (IOException e) {
            ctx.frame().toast(Toast.Kind.ERROR, "Could not save the playlist", e.getMessage());
        }
    }

    private void exportCsv(List<RankedSong> songs) {
        File file = chooseFile("Save spreadsheet", null, "ranked-maps.csv", "CSV spreadsheet", "csv");
        if (file == null) return;
        try {
            CsvExporter.write(file.toPath(), songs, ctx.state()::isInstalled);
            ctx.log().success("Saved " + Format.plural(songs.size(), "map", "maps") + " to " + file);
            ctx.frame().toast(Toast.Kind.SUCCESS, "Spreadsheet saved", file.getName());
        } catch (IOException e) {
            ctx.frame().toast(Toast.Kind.ERROR, "Could not save the spreadsheet", e.getMessage());
        }
    }

    /** The system save dialog; adds the extension if missing and never replaces a file unasked. Null if cancelled. */
    private File chooseFile(String title, Path dir, String name, String description, String extension) {
        // the operating system's own save dialog (FlatLaf falls back to Swing where there is none);
        // it asks before replacing a file itself
        SystemFileChooser chooser = new SystemFileChooser();
        chooser.setDialogTitle(title);
        chooser.setFileFilter(new SystemFileChooser.FileNameExtensionFilter(description + " (*." + extension + ")", extension));
        chooser.putPlatformProperty(SystemFileChooser.WINDOWS_DEFAULT_EXTENSION, extension); // Windows adds it itself
        if (dir != null && Files.isDirectory(dir)) chooser.setCurrentDirectory(dir.toFile());
        File start = chooser.getCurrentDirectory();
        chooser.setSelectedFile(start != null ? new File(start, name) : new File(name));
        if (chooser.showSaveDialog(ctx.frame()) != SystemFileChooser.APPROVE_OPTION || chooser.getSelectedFile() == null) return null;
        File file = chooser.getSelectedFile();
        if (file.getName().toLowerCase(java.util.Locale.ROOT).endsWith("." + extension)) return file;
        // the extension was added here, so this name was not checked by the dialog
        file = new File(file.getParentFile(), file.getName() + "." + extension);
        if (file.exists() && javax.swing.JOptionPane.showConfirmDialog(ctx.frame(), file.getName() + " already exists. Replace it?",
                title, javax.swing.JOptionPane.YES_NO_OPTION, javax.swing.JOptionPane.WARNING_MESSAGE) != javax.swing.JOptionPane.YES_OPTION) {
            return null;
        }
        return file;
    }

    private static String safeName(String s) {
        String clean = s.replaceAll("[<>:\"/\\\\|?*\\p{Cntrl}]", "_").trim();
        return clean.isEmpty() ? "playlist" : clean;
    }

    // ---------------------------------------------------------------- model and renderers

    private final class SongModel extends AbstractTableModel {
        private List<RankedSong> rows = List.of();

        void setRows(List<RankedSong> list) {
            rows = List.copyOf(list);
            fireTableDataChanged();
        }

        @Override
        public int getRowCount() {
            return rows.size();
        }

        @Override
        public int getColumnCount() {
            return COLUMNS.length;
        }

        @Override
        public String getColumnName(int c) {
            return COLUMNS[c];
        }

        @Override
        public Class<?> getColumnClass(int c) {
            return switch (c) {
                case SS, BL, BPM -> Double.class;
                case LENGTH -> Integer.class;
                case RANKED -> Long.class;
                case MAPPER -> String.class;
                case STATUS -> AppState.Status.class;
                case ACC, PP -> Double.class;
                default -> RankedSong.class;
            };
        }

        @Override
        public Object getValueAt(int r, int c) {
            RankedSong s = rows.get(r);
            return switch (c) {
                case MAPPER -> s.mapper();
                case SS -> s.maxStars(Platform.SCORESABER);
                case BL -> s.maxStars(Platform.BEATLEADER);
                case BPM -> s.bpm();
                case LENGTH -> s.duration();
                case RANKED -> s.rankedAt();
                case STATUS -> ctx.state().status(s);
                case ACC -> {
                    ScoreBook.SongStats st = ctx.state().scores().stats(s);
                    yield st.best() != null && st.best().hasAccuracy() ? st.best().accuracy() : -1.0;
                }
                case PP -> {
                    ScoreBook.SongStats st = ctx.state().scores().stats(s);
                    yield st.bestPp() != null ? st.bestPp().pp() : -1.0;
                }
                default -> s;
            };
        }
    }

    /** Base renderer: paints the selection like the LaF, with our own content on top. */
    private abstract static class PaintedCell extends JComponent implements TableCellRenderer {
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

    private final class CoverRenderer extends PaintedCell {
        @Override
        void paintCell(Graphics2D g) {
            RankedSong s = (RankedSong) value;
            int size = getHeight() - px(12);
            Widgets.paintCover(g, ctx.covers().thumbnail(s), s.hash(), px(12), px(6), size, px(10));
        }
    }

    private static final class SongRenderer extends PaintedCell {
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
            g.drawString(Theme.ellipsize(s.artist().isEmpty() ? "–" : s.artist(), fm, w), x, top + lineH + fm.getAscent());
        }
    }

    private static final class StarsRenderer extends PaintedCell {
        private final Platform platform;

        StarsRenderer(Platform platform) {
            this.platform = platform;
        }

        @Override
        void paintCell(Graphics2D g) {
            double stars = (Double) value;
            g.setFont(Theme.font(Font.BOLD, -1));
            FontMetrics fm = g.getFontMetrics();
            int y = (getHeight() - fm.getHeight()) / 2 + fm.getAscent();
            if (stars <= 0) {
                g.setColor(dimFg());
                g.drawString("–", px(8), y);
                return;
            }
            String text = Format.stars(stars);
            Color c = Theme.platform(platform);
            int dot = px(8);
            g.setColor(c);
            g.fillOval(px(4), (getHeight() - dot) / 2, dot, dot);
            g.setColor(fg());
            g.drawString(text, px(4) + dot + px(6), y);
        }
    }

    /** One colored chip per ranked difficulty: E N H X X+. */
    private static final class DifficultyRenderer extends PaintedCell {
        @Override
        void paintCell(Graphics2D g) {
            RankedSong s = (RankedSong) value;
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
                boolean has = s.difficultyNames().contains(d);
                Color c = Theme.difficulty(d);
                if (has) {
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

    /**
     * Your best accuracy (or pp) on the map, with a dot in the color of the platform the score is
     * from, and "FC" for a full combo. "–" when you have not played it.
     */
    private final class ScoreRenderer extends PaintedCell {
        private final boolean accuracy;

        ScoreRenderer(boolean accuracy) {
            this.accuracy = accuracy;
        }

        @Override
        void paintCell(Graphics2D g) {
            RankedSong song = model.rows.get(table.convertRowIndexToModel(row));
            ScoreBook.SongStats st = ctx.state().scores().stats(song);
            PlayerScore score = accuracy ? st.best() : st.bestPp();
            g.setFont(Theme.font(Font.BOLD, -1));
            FontMetrics fm = g.getFontMetrics();
            int y = (getHeight() - fm.getHeight()) / 2 + fm.getAscent();
            if (score == null || (accuracy && !score.hasAccuracy())) {
                g.setColor(dimFg());
                g.drawString("–", px(8), y);
                return;
            }
            String text = accuracy ? Format.accuracy(score.accuracy()) : Format.count(Math.round(score.pp()));
            int dot = px(8);
            g.setColor(Theme.platform(score.platform()));
            g.fillOval(px(4), (getHeight() - dot) / 2, dot, dot);
            int x = px(4) + dot + px(6);
            g.setColor(fg());
            g.drawString(text, x, y);
            if (accuracy && score.fullCombo()) {
                Font f = Theme.font(Font.BOLD, -4);
                FontMetrics small = getFontMetrics(f);
                int w = small.stringWidth("FC") + px(8);
                int h = px(16);
                int px0 = x + fm.stringWidth(text) + px(6);
                if (px0 + w <= getWidth()) Widgets.Pill.paint(g, "FC", Theme.SUCCESS, px0, (getHeight() - h) / 2, w, h, f);
            }
        }
    }

    private final class StatusRenderer extends PaintedCell {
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

    private static final class DimRenderer extends DefaultTableCellRenderer {
        @Override
        public Component getTableCellRendererComponent(JTable t, Object v, boolean sel, boolean focus, int row, int col) {
            String text = switch (v) {
                case Double d when col == BPM -> Format.bpm(d);
                case Integer i when col == LENGTH -> Format.length(i);
                case Long l when col == RANKED -> Format.date(l);
                case null -> "";
                default -> v.toString();
            };
            super.getTableCellRendererComponent(t, text, sel, false, row, col);
            setForeground(sel ? t.getSelectionForeground() : Theme.dim());
            setHorizontalAlignment(SwingConstants.LEADING);
            setBorder(Theme.pad(0, 6, 0, 6));
            return this;
        }
    }
}
