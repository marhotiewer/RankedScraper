package io.github.marhotiewer.gui;

import com.formdev.flatlaf.util.SystemFileChooser;
import io.github.marhotiewer.PlayerScore;
import io.github.marhotiewer.PlaylistFile;
import io.github.marhotiewer.PlaylistRecipe;
import io.github.marhotiewer.PlaylistWriter;
import io.github.marhotiewer.RankedDifficulty;
import io.github.marhotiewer.RankedSong;

import javax.swing.BorderFactory;
import javax.swing.DefaultListModel;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JMenuItem;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JPopupMenu;
import javax.swing.JScrollPane;
import javax.swing.JTable;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.ListCellRenderer;
import javax.swing.ListSelectionModel;
import javax.swing.SwingConstants;
import javax.swing.SwingUtilities;
import javax.swing.Timer;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.table.AbstractTableModel;
import javax.swing.table.TableCellRenderer;
import javax.swing.table.TableColumn;
import java.awt.BorderLayout;
import java.awt.CardLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import static io.github.marhotiewer.gui.Theme.GAP;
import static io.github.marhotiewer.gui.Theme.MARGIN;
import static io.github.marhotiewer.gui.Theme.SECTION;
import static io.github.marhotiewer.gui.Theme.px;

/**
 * The playlists in your Playlists folder: see what is in them and what you are missing, make new
 * ones from filters (e.g. every map you have not full combo'd between 6 and 9 stars), update them
 * with your newest scores, edit, import or delete them, and download just the maps in a playlist.
 */
@SuppressWarnings("serial") // Swing components are never serialized here
final class PlaylistsPage extends Page {

    private static final String[] COLUMNS = {"", "Song", "Difficulties", "Stars", "Your acc", "Status"};
    private static final int COVER = 0, SONG = 1, DIFFS = 2, STARS = 3, ACC = 4, STATUS = 5;
    private static final String[] COLUMN_TIPS = {null, null,
            "The difficulties this playlist highlights in game",
            "Star rating of the hardest highlighted difficulty (the dot shows the platform)",
            "Your lowest accuracy on the highlighted difficulties: what there is to improve",
            "Whether the map is in your songs folder"};
    private static final int LIST_WIDTH = 300;
    private static final int DETAIL_COVER = 112;

    /** One song of the shown playlist: the playlist's entry and the map (ranked, or a stand-in). */
    private record Row(PlaylistFile.Song entry, RankedSong song) { }

    private final PlaylistLibrary library;

    private final CardLayout bodyCards = new CardLayout();
    private final JPanel body = Widgets.transparent(bodyCards);
    private final JLabel emptyTitle = new JLabel();
    private final JLabel emptyText = Widgets.dim("");
    private final JPanel emptyButtons = Widgets.transparent(null);

    private final JTextField search = new JTextField();
    private final DefaultListModel<PlaylistFile> listModel = new DefaultListModel<>();
    private final JList<PlaylistFile> list = new JList<>(listModel);
    private final JLabel countLabel = Widgets.dim("");
    private final JButton newButton;
    private final JButton importButton;
    private final JButton folderButton;

    // details of the selected playlist
    private final CoverView cover = new CoverView();
    private final JLabel title = new JLabel();
    private final JLabel meta = Widgets.small("");
    private final JLabel description = Widgets.dim("");
    private final JLabel filters = Widgets.small("");
    private final JPanel pills = Widgets.transparent(null);
    private final JButton download;
    private final JButton update;
    private final JButton changeFilters;
    private final JButton edit;
    private final JButton delete;

    private final SongsModel model = new SongsModel();
    private final JTable table = new JTable(model);
    private TableColumn accColumn;

    private PlaylistFile shown; // the playlist in the details, or null
    private boolean filling;    // the list is being refilled: its selection events are not choices
    private Path select;        // select this file once the folder was read again
    private final Timer repaintRows = new Timer(200, e -> {
        if (model.getRowCount() > 0) model.fireTableRowsUpdated(0, model.getRowCount() - 1);
        updateDetails();
    });

    PlaylistsPage(Ctx ctx) {
        super(ctx);
        this.library = ctx.playlists();
        repaintRows.setRepeats(false);

        newButton = Widgets.primary("New playlist", Icons.of(Icons.Kind.PLAYLIST, 16, Color.WHITE), this::newPlaylist);
        newButton.setToolTipText("Make a playlist from filters, such as the maps you have not full combo'd");
        importButton = Widgets.button("Import…", Icons.of(Icons.Kind.DOWNLOAD, 16), this::importPlaylist);
        importButton.setToolTipText("Copy a playlist file into your Playlists folder");
        folderButton = Widgets.button(SongActions.isMac() ? "Show in Finder" : "Open folder", Icons.of(Icons.Kind.FOLDER, 16), () -> {
            if (library.dir() != null) SongActions.openFolder(ctx, library.dir());
        });
        folderButton.setToolTipText("Open your Playlists folder");
        JButton refreshButton = Widgets.button("Refresh", Icons.of(Icons.Kind.SYNC, 16), library::refresh);
        refreshButton.setToolTipText("Read the Playlists folder again");

        download = Widgets.primary("Download missing", Icons.of(Icons.Kind.DOWNLOAD, 16, Color.WHITE), this::downloadMissing);
        update = Widgets.button("Update", Icons.of(Icons.Kind.SYNC, 16), this::updateFromRecipe);
        update.setToolTipText("Make the playlist again from its filters, with your newest scores and ranked maps");
        changeFilters = Widgets.button("Filters…", null, this::changeFilters);
        changeFilters.setToolTipText("Change the filters this playlist is made from");
        edit = Widgets.button("Rename…", null, this::editDetails);
        edit.setToolTipText("Change the title and description");
        delete = Widgets.button("Delete", null, this::deletePlaylist);
        delete.setToolTipText("Delete the playlist file; the maps in it stay installed");

        // ---- top bar: search the playlists, then the folder actions
        search.putClientProperty("JTextField.placeholderText", "Search playlists…");
        search.putClientProperty("JTextField.leadingIcon", Icons.of(Icons.Kind.SEARCH, 16));
        search.putClientProperty("JTextField.showClearButton", true);
        search.getDocument().addDocumentListener(new DocumentListener() {
            @Override public void insertUpdate(DocumentEvent e) { fillList(); }
            @Override public void removeUpdate(DocumentEvent e) { fillList(); }
            @Override public void changedUpdate(DocumentEvent e) { fillList(); }
        });
        search.setPreferredSize(new Dimension(px(LIST_WIDTH), search.getPreferredSize().height));
        JPanel top = Widgets.transparent(new BorderLayout(px(SECTION), 0));
        top.add(search, BorderLayout.WEST);
        top.add(Widgets.row(GAP, importButton, folderButton, refreshButton, newButton), BorderLayout.EAST);

        // ---- the list of playlists
        list.setCellRenderer(new PlaylistRenderer());
        list.setFixedCellHeight(px(64));
        list.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        list.addListSelectionListener(e -> {
            if (!e.getValueIsAdjusting() && !filling) show(list.getSelectedValue());
        });
        list.addMouseListener(new MouseAdapter() {
            @Override public void mousePressed(MouseEvent e) { listMenu(e); }
            @Override public void mouseReleased(MouseEvent e) { listMenu(e); }
        });
        JScrollPane listScroll = new JScrollPane(list);
        listScroll.setBorder(BorderFactory.createEmptyBorder());
        Widgets.Card listCard = new Widgets.Card(new BorderLayout()) {
            @Override
            public void updateUI() {
                super.updateUI();
                if (list != null) list.setBackground(Theme.card());
            }
        };
        list.setBackground(Theme.card());
        listCard.setBorder(Theme.pad(6, 6, 6, 6));
        listCard.add(listScroll, BorderLayout.CENTER);
        listCard.setPreferredSize(new Dimension(px(LIST_WIDTH), 10));

        JPanel main = Widgets.transparent(new BorderLayout(px(SECTION), 0));
        main.add(listCard, BorderLayout.WEST);
        main.add(detailCard(), BorderLayout.CENTER);

        body.add(main, "main");
        body.add(emptyCard(), "empty");

        JPanel bottom = Widgets.transparent(new BorderLayout(px(GAP), 0));
        bottom.add(countLabel, BorderLayout.CENTER); // a long folder path ends in "…" instead of being cut off

        JPanel content = Widgets.transparent(new BorderLayout(0, px(SECTION - 4)));
        content.setBorder(Theme.pad(4, MARGIN, MARGIN - 4, MARGIN));
        content.add(top, BorderLayout.NORTH);
        content.add(body, BorderLayout.CENTER);
        content.add(bottom, BorderLayout.SOUTH);
        add(content, BorderLayout.CENTER);

        library.addListener(this::libraryChanged);
        ctx.state().addListener(change -> {
            switch (change) {
                case SONGS, LIBRARY, SCORES -> {
                    updateAccColumn();
                    refreshRows();
                    list.repaint();
                }
                case STATUS -> {
                    if (!repaintRows.isRunning()) repaintRows.start(); // throttled: at most every 200 ms
                    list.repaint();
                }
                case JOB -> updateDetails();
                default -> { }
            }
        });
        ctx.covers().addListener(table::repaint);
        updateAccColumn();
        libraryChanged();
    }

    @Override
    String title() {
        return "Playlists";
    }

    @Override
    String subtitle() {
        return "Make playlists from filters and download just the maps in them";
    }

    @Override
    void shown() {
        library.refresh(); // playlists may have been changed in game or by other tools
    }

    // ---------------------------------------------------------------- layout

    private JComponent detailCard() {
        title.setFont(Theme.font(Font.BOLD, 7));
        description.setVerticalAlignment(SwingConstants.TOP);
        filters.setIcon(Icons.of(Icons.Kind.SEARCH, 14, Theme.accent()));
        filters.setIconTextGap(px(6));
        pills.setLayout(new javax.swing.BoxLayout(pills, javax.swing.BoxLayout.X_AXIS));

        JPanel text = Widgets.column(4, title, meta, filters, description, pills);
        JPanel head = Widgets.transparent(new BorderLayout(px(SECTION + 2), 0));
        head.add(cover, BorderLayout.WEST);
        head.add(text, BorderLayout.CENTER);

        JPanel actions = Widgets.transparent(new BorderLayout(px(GAP), 0));
        actions.add(Widgets.row(GAP, download, update, changeFilters), BorderLayout.WEST);
        actions.add(Widgets.row(GAP, edit, delete), BorderLayout.EAST);

        JPanel top = Widgets.transparent(new BorderLayout(0, px(SECTION)));
        top.add(head, BorderLayout.CENTER);
        top.add(actions, BorderLayout.SOUTH);

        setupTable();
        JScrollPane tableScroll = new JScrollPane(table);
        tableScroll.setBorder(BorderFactory.createMatteBorder(1, 0, 0, 0, Theme.border()));
        tableScroll.getViewport().setBackground(Theme.card());

        Widgets.Card card = new Widgets.Card(new BorderLayout(0, px(SECTION))) {
            @Override
            public void updateUI() {
                super.updateUI();
                if (tableScroll != null) {
                    tableScroll.getViewport().setBackground(Theme.card());
                    tableScroll.setBorder(BorderFactory.createMatteBorder(1, 0, 0, 0, Theme.border()));
                }
            }
        };
        card.setBorder(Theme.pad(SECTION + 2, SECTION + 2, 6, SECTION + 2));
        card.add(top, BorderLayout.NORTH);
        card.add(tableScroll, BorderLayout.CENTER);
        return card;
    }

    private JComponent emptyCard() {
        JLabel icon = new JLabel(Icons.of(Icons.Kind.PLAYLIST, 44, Theme.accent()));
        emptyTitle.setFont(Theme.font(Font.BOLD, 6));
        emptyButtons.setLayout(new javax.swing.BoxLayout(emptyButtons, javax.swing.BoxLayout.X_AXIS));
        JPanel col = Widgets.transparent(null);
        col.setLayout(new javax.swing.BoxLayout(col, javax.swing.BoxLayout.Y_AXIS));
        for (JComponent c : new JComponent[]{icon, emptyTitle, emptyText, emptyButtons}) c.setAlignmentX(Component.CENTER_ALIGNMENT);
        emptyText.setHorizontalAlignment(SwingConstants.CENTER);
        col.add(icon);
        col.add(javax.swing.Box.createVerticalStrut(px(SECTION)));
        col.add(emptyTitle);
        col.add(javax.swing.Box.createVerticalStrut(px(GAP)));
        col.add(emptyText);
        col.add(javax.swing.Box.createVerticalStrut(px(SECTION + 4)));
        col.add(emptyButtons);
        Widgets.Card card = new Widgets.Card(new BorderLayout());
        card.add(Widgets.centered(col), BorderLayout.CENTER);
        return card;
    }

    private void showEmpty(String heading, String text, JButton... buttons) {
        emptyTitle.setText(heading);
        emptyText.setText("<html><div style='text-align:center;width:" + px(380) + "px'>" + text + "</div></html>");
        emptyButtons.removeAll();
        for (int i = 0; i < buttons.length; i++) {
            if (i > 0) emptyButtons.add(javax.swing.Box.createHorizontalStrut(px(GAP)));
            emptyButtons.add(buttons[i]);
        }
        emptyButtons.revalidate();
        bodyCards.show(body, "empty");
    }

    // ---------------------------------------------------------------- the list

    private void libraryChanged() {
        if (!library.loaded()) {
            countLabel.setText("Reading your playlists…");
            showEmpty("Reading your playlists…", " ");
            return;
        }
        fillList();
        Path dir = library.dir();
        for (JButton b : new JButton[]{newButton, importButton, folderButton}) b.setEnabled(dir != null);
        Widgets.restylePrimary(newButton);
        int unreadable = library.unreadable().size();
        countLabel.setText(dir == null ? "No Playlists folder"
                : Format.plural(library.playlists().size(), "playlist", "playlists") + " in " + dir
                + (unreadable > 0 ? "  ·  " + Format.plural(unreadable, "file", "files") + " could not be read (see Activity)" : ""));
        for (PlaylistFile.Unreadable u : library.unreadable()) ctx.log().warn("Playlist " + u.path().getFileName() + " could not be read: " + u.reason());
        if (library.error() != null) ctx.log().warn("Could not read the Playlists folder: " + library.error());
    }

    /** Fills the list from the library, filtered by the search, keeping the selection. */
    private void fillList() {
        Path keep = select != null ? select : shown != null ? shown.path() : null;
        select = null;
        String q = search.getText().trim().toLowerCase(Locale.ROOT);
        List<PlaylistFile> items = new ArrayList<>();
        for (PlaylistFile p : library.playlists()) {
            if (q.isEmpty() || (p.title() + "\n" + p.author() + "\n" + p.description()).toLowerCase(Locale.ROOT).contains(q)) items.add(p);
        }
        filling = true;
        try {
            listModel.clear();
            listModel.addAll(items);
        } finally {
            filling = false;
        }

        if (library.dir() == null) {
            showEmpty("Choose your Playlists folder", "Select the Playlists folder of your Beat Saber install, next to Beat Saber_Data. "
                            + "Find Beat Saber in Settings can also set it for you.",
                    Widgets.primary("Choose Playlists folder", Icons.of(Icons.Kind.FOLDER, 16, Color.WHITE), ctx.frame()::choosePlaylistsFolder),
                    Widgets.button("Open Settings", Icons.of(Icons.Kind.SETTINGS, 16), () -> ctx.frame().showPage(SettingsPage.class)));
            show(null);
            return;
        }
        if (library.playlists().isEmpty()) {
            showEmpty("No playlists yet", ctx.state().hasAccounts()
                            ? "Make one from filters, for example every map you have not full combo'd between 6 and 9 stars. "
                            + "Then download just the maps in it."
                            : "Make one from filters, for example every missing map between 6 and 9 stars. Link your accounts in "
                            + "Settings to make playlists of maps you can improve.",
                    Widgets.primary("New playlist", Icons.of(Icons.Kind.PLAYLIST, 16, Color.WHITE), this::newPlaylist),
                    Widgets.button("Import…", Icons.of(Icons.Kind.DOWNLOAD, 16), this::importPlaylist));
            show(null);
            return;
        }
        bodyCards.show(body, "main");
        int index = 0;
        for (int i = 0; i < items.size(); i++) if (items.get(i).path().equals(keep)) index = i;
        if (items.isEmpty()) {
            show(null);
        } else {
            filling = true;
            try {
                list.setSelectedIndex(index);
            } finally {
                filling = false;
            }
            list.ensureIndexIsVisible(index);
            show(items.get(index));
        }
    }

    // ---------------------------------------------------------------- details

    private void show(PlaylistFile p) {
        boolean other = shown == null || p == null || !shown.path().equals(p.path());
        boolean changed = other || !shown.equals(p);
        shown = p;
        if (changed) refreshRows(); // the same file read again unchanged keeps its rows, selection and scroll
        if (other && model.getRowCount() > 0) table.scrollRectToVisible(table.getCellRect(0, 0, true));
        updateDetails();
    }

    private void refreshRows() {
        List<Row> rows = new ArrayList<>();
        if (shown != null) for (PlaylistFile.Song s : shown.songs()) rows.add(new Row(s, ctx.controller().songFor(s)));
        model.setRows(rows);
    }

    private void updateDetails() {
        PlaylistFile p = shown;
        boolean idle = !ctx.state().busy();
        if (p == null) {
            title.setText(" ");
            meta.setText(" ");
            description.setText(" ");
            filters.setVisible(false);
            pills.removeAll();
            cover.image = null;
            cover.seed = "";
            cover.repaint();
            for (JButton b : new JButton[]{download, update, changeFilters, edit, delete}) b.setEnabled(false);
            Widgets.restylePrimary(download);
            return;
        }
        title.setText(p.title());
        String file = p.path().getFileName().toString();
        Path dir = library.dir();
        Path parent = p.path().getParent();
        String where = dir != null && parent != null && !parent.equals(dir) ? dir.relativize(parent) + File.separator + file : file;
        meta.setText((p.author().isEmpty() ? "" : "By " + p.author() + "  ·  ") + where + "  ·  changed " + Format.date(p.modified() / 1000));
        // a description generated from the filters says nothing the filters line does not
        boolean ownWords = !p.description().isEmpty() && !(p.hasRecipe() && p.description().startsWith(p.recipe().describe()));
        description.setText(ownWords ? "<html><div style='width:" + px(440) + "px'>" + escape(shorten(p.description(), 220)) + "</div></html>" : "");
        description.setVisible(ownWords);
        filters.setVisible(p.hasRecipe());
        if (p.hasRecipe()) {
            filters.setText("Made from filters: " + p.recipe().describe());
            filters.setToolTipText(p.recipe().describe() + ", " + p.recipe().order().toString().toLowerCase(Locale.ROOT));
        }
        cover.image = library.cover(p);
        cover.seed = p.title();
        cover.repaint();

        int total = p.songs().size();
        int installed = 0;
        int ranked = 0;
        for (PlaylistFile.Song s : p.songs()) {
            if (ctx.state().isInstalled(s.hash())) installed++;
            if (ctx.state().song(s.hash()) != null) ranked++;
        }
        int missing = total - installed;
        boolean scanned = ctx.state().libraryScanned();
        pills.removeAll();
        addPill(Format.plural(total, "map", "maps"), Theme.accent());
        if (scanned) {
            if (installed > 0) addPill(Format.count(installed) + " installed", Theme.SUCCESS);
            if (missing > 0) addPill(Format.count(missing) + " missing", Theme.WARNING);
        } else {
            addPill("Folder not scanned", Theme.dim());
        }
        if (ctx.state().hasSongs()) addPill(ranked == total ? "All ranked" : Format.count(ranked) + " ranked", Theme.SCORESABER);
        pills.revalidate();
        pills.repaint();

        boolean folder = ctx.state().songsDir() != null && scanned;
        download.setText(!scanned || missing > 0 ? "Download " + (scanned ? Format.count(missing) + " missing" : "missing") : "All installed");
        download.setEnabled(idle && folder && missing > 0);
        download.setToolTipText(ctx.state().songsDir() == null ? "Choose your songs folder first"
                : !scanned ? "Your songs folder has not been scanned yet"
                : !idle ? "Wait for the running job to finish"
                : missing > 0 ? "Download the maps in this playlist that you don't have yet" : null);
        Widgets.restylePrimary(download);
        boolean recipe = p.hasRecipe();
        update.setVisible(recipe);
        changeFilters.setVisible(recipe);
        boolean needsAccount = recipe && p.recipe().usesScores() && !ctx.state().hasAccounts();
        update.setEnabled(recipe && ctx.state().hasSongs() && !needsAccount);
        update.setToolTipText(needsAccount ? "Link your account in Settings: these filters use your scores"
                : !ctx.state().hasSongs() ? "Sync the ranked lists first"
                : "Make the playlist again from its filters, with your newest scores and ranked maps");
        changeFilters.setEnabled(recipe && ctx.state().hasSongs());
        edit.setEnabled(true);
        delete.setEnabled(true);
    }

    private void addPill(String text, Color color) {
        if (pills.getComponentCount() > 0) pills.add(javax.swing.Box.createHorizontalStrut(px(6)));
        pills.add(new Widgets.Pill(text, color, 0));
    }

    private static String shorten(String s, int max) {
        String one = s.replaceAll("\\s+", " ").trim();
        return one.length() <= max ? one : one.substring(0, max - 1).trim() + "…";
    }

    private static String escape(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    // ---------------------------------------------------------------- actions

    private void newPlaylist() {
        Path dir = ctx.controller().playlistsDir();
        if (dir == null) {
            ctx.frame().toast(Toast.Kind.WARNING, "No Playlists folder", "Choose your Playlists folder first.");
            return;
        }
        if (!ctx.state().hasSongs()) {
            ctx.frame().toast(Toast.Kind.INFO, "Sync first", "Press Sync to fetch the ranked lists; playlists are made from them.");
            return;
        }
        PlaylistDialog.Choice c = PlaylistDialog.create(ctx);
        if (c == null) return;
        Path file = uniqueFile(dir, safeName(c.title()), ".bplist");
        List<PlaylistRecipe.Pick> picks = build(c.recipe());
        try {
            Files.createDirectories(dir);
            PlaylistWriter.write(file, c.title(), c.recipe().describe() + ". Made with RankedScraper.", picks, c.recipe());
        } catch (IOException e) {
            ctx.frame().toast(Toast.Kind.ERROR, "Could not save the playlist", e.getMessage());
            return;
        }
        ctx.log().success("Made the playlist “" + c.title() + "”: " + Format.plural(picks.size(), "map", "maps") + " (" + file + ")");
        ctx.frame().toast(Toast.Kind.SUCCESS, "Playlist made", c.title() + " · " + Format.plural(picks.size(), "map", "maps"));
        select = file;
        search.setText("");
        library.refresh();
        if (c.download()) ctx.controller().download(picks.stream().map(PlaylistRecipe.Pick::song).toList());
    }

    private List<PlaylistRecipe.Pick> build(PlaylistRecipe recipe) {
        return recipe.build(ctx.state().songs(), ctx.state().scores(), ctx.state()::isInstalled);
    }

    /** Makes the playlist again from its filters, with the newest scores and ranked list. */
    private void updateFromRecipe() {
        PlaylistFile p = shown;
        if (p == null || !p.hasRecipe()) return;
        rewrite(p, p.title(), p.recipe());
    }

    private void changeFilters() {
        PlaylistFile p = shown;
        if (p == null || !p.hasRecipe()) return;
        PlaylistDialog.Choice c = PlaylistDialog.edit(ctx, p.title(), p.recipe());
        if (c == null) return;
        if (rewrite(p, c.title(), c.recipe()) && c.download()) ctx.controller().download(build(c.recipe()).stream().map(PlaylistRecipe.Pick::song).toList());
    }

    /** Writes the playlist again from a recipe; keeps a description you wrote yourself. */
    private boolean rewrite(PlaylistFile p, String newTitle, PlaylistRecipe recipe) {
        List<PlaylistRecipe.Pick> picks = build(recipe);
        String generated = p.recipe().describe() + ". Made with RankedScraper.";
        String desc = p.description().isEmpty() || p.description().equals(generated)
                ? recipe.describe() + ". Made with RankedScraper." : p.description();
        try {
            PlaylistWriter.write(p.path(), newTitle, desc, picks, recipe);
        } catch (IOException e) {
            ctx.frame().toast(Toast.Kind.ERROR, "Could not update the playlist", e.getMessage());
            return false;
        }
        int before = p.songs().size();
        String change = picks.size() == before ? "still " + Format.plural(before, "map", "maps")
                : Format.count(before) + " → " + Format.plural(picks.size(), "map", "maps");
        ctx.log().success("Updated the playlist “" + newTitle + "”: " + change);
        ctx.frame().toast(Toast.Kind.SUCCESS, "Playlist updated", newTitle + " · " + change);
        select = p.path();
        library.refresh();
        return true;
    }

    private void downloadMissing() {
        if (shown != null) ctx.controller().downloadPlaylist(shown);
    }

    private void editDetails() {
        PlaylistFile p = shown;
        if (p == null) return;
        JTextField name = new JTextField(p.title(), 30);
        JTextArea text = new JTextArea(p.description(), 4, 30);
        text.setLineWrap(true);
        text.setWrapStyleWord(true);
        JScrollPane textScroll = new JScrollPane(text);
        JPanel form = Widgets.column(6, Widgets.dim("Title"), name, Widgets.transparent(null), Widgets.dim("Description"), textScroll);
        form.setOpaque(false);
        SwingUtilities.invokeLater(name::requestFocusInWindow);
        int answer = JOptionPane.showConfirmDialog(ctx.frame(), form, "Rename playlist", JOptionPane.OK_CANCEL_OPTION, JOptionPane.PLAIN_MESSAGE);
        if (answer != JOptionPane.OK_OPTION) return;
        String newTitle = name.getText().trim();
        if (newTitle.isEmpty()) {
            ctx.frame().toast(Toast.Kind.WARNING, "Not renamed", "A playlist needs a title.");
            return;
        }
        try {
            PlaylistFile.edit(p.path(), newTitle, text.getText());
        } catch (IOException e) {
            ctx.frame().toast(Toast.Kind.ERROR, "Could not change the playlist", e.getMessage());
            return;
        }
        ctx.log().info("Renamed the playlist “" + p.title() + "” to “" + newTitle + "”");
        select = p.path();
        library.refresh();
    }

    private void deletePlaylist() {
        PlaylistFile p = shown;
        if (p == null) return;
        boolean trash = java.awt.Desktop.isDesktopSupported() && java.awt.Desktop.getDesktop().isSupported(java.awt.Desktop.Action.MOVE_TO_TRASH);
        String where = trash ? (SongActions.isMac() ? "the Trash" : "the Recycle Bin") : null;
        int answer = JOptionPane.showConfirmDialog(ctx.frame(),
                "Delete the playlist “" + p.title() + "”?\n" + (where != null ? "The file goes to " + where + "." : "The file is deleted for good.")
                        + " The maps in it stay installed.",
                "Delete playlist", JOptionPane.OK_CANCEL_OPTION, JOptionPane.WARNING_MESSAGE);
        if (answer != JOptionPane.OK_OPTION) return;
        try {
            if (!(trash && java.awt.Desktop.getDesktop().moveToTrash(p.path().toFile()))) Files.delete(p.path());
        } catch (IOException | RuntimeException e) {
            ctx.frame().toast(Toast.Kind.ERROR, "Could not delete the playlist", Controller.describe(e));
            return;
        }
        ctx.log().info("Deleted the playlist “" + p.title() + "” (" + p.path().getFileName() + ")");
        ctx.frame().toast(Toast.Kind.INFO, "Playlist deleted", p.title());
        int index = list.getSelectedIndex();
        select = index + 1 < listModel.size() ? listModel.get(index + 1).path() : index > 0 ? listModel.get(index - 1).path() : null;
        library.refresh();
    }

    private void importPlaylist() {
        Path dir = ctx.controller().playlistsDir();
        if (dir == null) {
            ctx.frame().toast(Toast.Kind.WARNING, "No Playlists folder", "Choose your Playlists folder first.");
            return;
        }
        SystemFileChooser chooser = new SystemFileChooser();
        chooser.setDialogTitle("Import a playlist");
        chooser.setFileFilter(new SystemFileChooser.FileNameExtensionFilter("Beat Saber playlist (*.bplist, *.json)", "bplist", "json"));
        if (chooser.showOpenDialog(ctx.frame()) != SystemFileChooser.APPROVE_OPTION || chooser.getSelectedFile() == null) return;
        Path source = chooser.getSelectedFile().toPath();
        PlaylistFile read;
        try {
            read = PlaylistFile.read(source);
        } catch (IOException e) {
            ctx.frame().toast(Toast.Kind.ERROR, "Not a playlist", source.getFileName() + ": " + e.getMessage());
            return;
        }
        if (source.toAbsolutePath().normalize().startsWith(dir.toAbsolutePath().normalize())) {
            ctx.frame().toast(Toast.Kind.INFO, "Already in your playlists", read.title());
            select = source;
            library.refresh();
            return;
        }
        String name = source.getFileName().toString();
        int dot = name.lastIndexOf('.');
        Path target = uniqueFile(dir, dot > 0 ? name.substring(0, dot) : name, dot > 0 ? name.substring(dot) : ".bplist");
        try {
            Files.createDirectories(dir);
            Files.copy(source, target);
        } catch (IOException e) {
            ctx.frame().toast(Toast.Kind.ERROR, "Could not import the playlist", Controller.describe(e));
            return;
        }
        ctx.log().success("Imported the playlist “" + read.title() + "” (" + Format.plural(read.songs().size(), "map", "maps") + ")");
        ctx.frame().toast(Toast.Kind.SUCCESS, "Playlist imported", read.title() + " · " + Format.plural(read.songs().size(), "map", "maps"));
        select = target;
        search.setText("");
        library.refresh();
    }

    /** dir/name.ext, or dir/name (2).ext and so on if that exists. */
    static Path uniqueFile(Path dir, String name, String extension) {
        String base = name;
        try {
            dir.resolve(base + extension);
        } catch (java.nio.file.InvalidPathException e) {
            // this system cannot write some character of the name in a file name: keep the plain letters
            base = java.text.Normalizer.normalize(name, java.text.Normalizer.Form.NFD).replaceAll("[^\\x20-\\x7E]", "")
                    .replaceAll("\\s+", " ").trim();
            if (base.isEmpty()) base = "Playlist";
        }
        Path file = dir.resolve(base + extension);
        for (int i = 2; Files.exists(file); i++) file = dir.resolve(base + " (" + i + ")" + extension);
        return file;
    }

    /** A file name from a title: no characters Windows forbids, not too long. */
    static String safeName(String s) {
        String clean = s.replaceAll("[<>:\"/\\\\|?*\\p{Cntrl}]", "_").replaceAll("[. ]+$", "").trim();
        if (clean.length() > 80) clean = clean.substring(0, 80).trim();
        return clean.isEmpty() ? "Playlist" : clean;
    }

    // ---------------------------------------------------------------- menus

    private void listMenu(MouseEvent e) {
        if (!e.isPopupTrigger()) return;
        int index = list.locationToIndex(e.getPoint());
        if (index < 0 || !list.getCellBounds(index, index).contains(e.getPoint())) return;
        list.setSelectedIndex(index);
        PlaylistFile p = list.getSelectedValue();
        JPopupMenu menu = new JPopupMenu();
        JMenuItem d = item(download.getText(), Icons.Kind.DOWNLOAD, this::downloadMissing);
        d.setEnabled(download.isEnabled());
        menu.add(d);
        if (p.hasRecipe()) {
            JMenuItem u = item("Update from its filters", Icons.Kind.SYNC, this::updateFromRecipe);
            u.setEnabled(update.isEnabled());
            menu.add(u);
            menu.add(item("Change filters…", Icons.Kind.SEARCH, this::changeFilters)).setEnabled(changeFilters.isEnabled());
        }
        menu.addSeparator();
        menu.add(item("Rename…", Icons.Kind.PLAYLIST, this::editDetails));
        menu.add(item(SongActions.isMac() ? "Show in Finder" : "Open folder", Icons.Kind.FOLDER,
                () -> SongActions.openFolder(ctx, p.path().getParent())));
        menu.add(item("Copy " + p.songs().size() + " hashes", Icons.Kind.COPY, () -> SongActions.copy(ctx,
                String.join("\n", p.hashes()), p.songs().size() + " hashes")));
        menu.addSeparator();
        menu.add(item("Delete…", Icons.Kind.CLOSE, this::deletePlaylist));
        menu.show(list, e.getX(), e.getY());
    }

    private void songMenu(MouseEvent e) {
        if (!e.isPopupTrigger()) return;
        int row = table.rowAtPoint(e.getPoint());
        if (row < 0) return;
        if (!table.isRowSelected(row)) table.setRowSelectionInterval(row, row);
        List<Row> sel = selection();
        if (sel.isEmpty() || shown == null) return;
        RankedSong first = sel.getFirst().song();
        boolean ranked = ctx.state().song(first.hash()) != null;

        JPopupMenu menu = new JPopupMenu();
        if (sel.size() == 1) {
            if (ranked) menu.add(item("Details", Icons.Kind.INFO, () -> ctx.frame().showDetails(first)));
            Path folder = ctx.state().folderOf(first);
            if (folder != null) menu.add(item(SongActions.isMac() ? "Show in Finder" : "Open folder", Icons.Kind.FOLDER,
                    () -> SongActions.openFolder(ctx, folder)));
            if (menu.getComponentCount() > 0) menu.addSeparator();
        }
        List<RankedSong> missing = sel.stream().map(Row::song).filter(s -> !ctx.state().isInstalled(s)).toList();
        if (!missing.isEmpty()) {
            JMenuItem d = item(missing.size() == 1 ? "Download" : "Download " + missing.size() + " maps", Icons.Kind.DOWNLOAD,
                    () -> ctx.controller().download(missing));
            d.setEnabled(!ctx.state().busy() && ctx.state().songsDir() != null);
            menu.add(d);
        }
        menu.add(item(sel.size() == 1 ? "Remove from playlist" : "Remove " + sel.size() + " from playlist", Icons.Kind.CLOSE,
                () -> removeSongs(sel)));
        menu.addSeparator();
        if (sel.size() == 1) {
            if (!first.key().isEmpty()) menu.add(item("Copy !bsr " + first.key(), Icons.Kind.COPY, () -> SongActions.copy(ctx, first.bsrCommand(), "Request command")));
            menu.add(item("Copy hash", Icons.Kind.COPY, () -> SongActions.copy(ctx, first.hash(), "Hash")));
            List<SongActions.Link> links = SongActions.links(first);
            if (!links.isEmpty()) menu.addSeparator();
            for (SongActions.Link link : links) menu.add(item("Open on " + link.site(), Icons.Kind.LINK, () -> SongActions.browse(ctx, link.url())));
        } else {
            menu.add(item("Copy " + sel.size() + " hashes", Icons.Kind.COPY, () -> SongActions.copy(ctx,
                    String.join("\n", sel.stream().map(r -> r.song().hash()).toList()), sel.size() + " hashes")));
        }
        menu.show(table, e.getX(), e.getY());
    }

    private void removeSongs(List<Row> rows) {
        PlaylistFile p = shown;
        if (p == null) return;
        Set<String> hashes = new HashSet<>();
        for (Row r : rows) hashes.add(r.entry().hash());
        try {
            int removed = PlaylistFile.removeSongs(p.path(), hashes);
            ctx.log().info("Removed " + Format.plural(removed, "map", "maps") + " from the playlist “" + p.title() + "”");
        } catch (IOException e) {
            ctx.frame().toast(Toast.Kind.ERROR, "Could not change the playlist", e.getMessage());
            return;
        }
        select = p.path();
        library.refresh();
    }

    private static JMenuItem item(String text, Icons.Kind icon, Runnable action) {
        JMenuItem item = new JMenuItem(text, Icons.of(icon, 16));
        item.addActionListener(e -> action.run());
        return item;
    }

    // ---------------------------------------------------------------- song table

    private void setupTable() {
        table.setRowHeight(px(52));
        table.setShowGrid(false);
        table.setIntercellSpacing(new Dimension(0, 0));
        table.setFillsViewportHeight(true);
        table.setSelectionMode(ListSelectionModel.MULTIPLE_INTERVAL_SELECTION);
        table.getTableHeader().setReorderingAllowed(false);
        table.putClientProperty("JTable.showHorizontalLines", false);

        int[] widths = {60, 260, 140, 80, 104, 120};
        int[] minimum = {60, 120, 140, 76, 96, 104}; // all five difficulty chips; Stars fits "Unranked"
        for (int i = 0; i < widths.length; i++) {
            TableColumn col = table.getColumnModel().getColumn(i);
            col.setPreferredWidth(px(widths[i]));
            col.setMinWidth(px(minimum[i]));
        }
        TableColumn coverCol = table.getColumnModel().getColumn(COVER);
        coverCol.setMaxWidth(px(widths[COVER]));
        TableCellRenderer leading = (t, v, sel, focus, row, col) -> {
            Component c = t.getTableHeader().getDefaultRenderer().getTableCellRendererComponent(t, v, sel, focus, row, col);
            if (c instanceof JLabel l) {
                l.setHorizontalAlignment(SwingConstants.LEADING);
                l.setToolTipText(COLUMN_TIPS[t.convertColumnIndexToModel(col)]);
            }
            return c;
        };
        for (int i = 0; i < COLUMNS.length; i++) table.getColumnModel().getColumn(i).setHeaderRenderer(leading);
        table.getColumnModel().getColumn(COVER).setCellRenderer(new CoverCell());
        table.getColumnModel().getColumn(SONG).setCellRenderer(new SongCells.SongRenderer());
        table.getColumnModel().getColumn(DIFFS).setCellRenderer(new SongCells.DifficultyRenderer(v -> {
            Row r = (Row) v;
            if (!r.entry().difficulties().isEmpty()) return r.entry().difficulties().stream().map(PlaylistFile.Difficulty::name).toList();
            return r.song().difficultyNames(); // the playlist highlights none: show the ranked ones
        }));
        table.getColumnModel().getColumn(STARS).setCellRenderer(new StarsCell());
        table.getColumnModel().getColumn(ACC).setCellRenderer(new AccuracyCell());
        table.getColumnModel().getColumn(STATUS).setCellRenderer(new SongCells.StatusRenderer());
        accColumn = table.getColumnModel().getColumn(ACC);

        table.addMouseListener(new MouseAdapter() {
            @Override public void mousePressed(MouseEvent e) { songMenu(e); }
            @Override public void mouseReleased(MouseEvent e) { songMenu(e); }

            @Override
            public void mouseClicked(MouseEvent e) {
                if (SwingUtilities.isLeftMouseButton(e) && e.getClickCount() == 2) {
                    int row = table.rowAtPoint(e.getPoint());
                    if (row < 0) return;
                    RankedSong s = model.rows.get(row).song();
                    if (ctx.state().song(s.hash()) != null) ctx.frame().showDetails(s);
                }
            }
        });
    }

    /** "Your acc" is shown while an account is linked. */
    private void updateAccColumn() {
        javax.swing.table.TableColumnModel cm = table.getColumnModel();
        boolean present = false;
        for (int i = 0; i < cm.getColumnCount(); i++) if (cm.getColumn(i) == accColumn) present = true;
        if (ctx.state().hasAccounts() && !present) {
            cm.addColumn(accColumn);
            cm.moveColumn(cm.getColumnCount() - 1, table.convertColumnIndexToView(STATUS));
        } else if (!ctx.state().hasAccounts() && present) {
            cm.removeColumn(accColumn);
        }
    }

    private List<Row> selection() {
        List<Row> rows = new ArrayList<>();
        for (int r : table.getSelectedRows()) if (r < model.rows.size()) rows.add(model.rows.get(r));
        return rows;
    }

    /**
     * The ranked difficulties the playlist highlights, or all ranked ones if it highlights none. For a
     * playlist made from filters, only those on its platforms (a ScoreSaber playlist shows ScoreSaber stars).
     */
    private List<RankedDifficulty> highlighted(Row r) {
        PlaylistFile p = shown;
        List<RankedDifficulty> all = r.song().difficulties().stream()
                .filter(d -> p == null || !p.hasRecipe() || p.recipe().scope().counts(d.platform())).toList();
        if (r.entry().difficulties().isEmpty()) return all;
        List<RankedDifficulty> out = new ArrayList<>();
        for (RankedDifficulty d : all) {
            for (PlaylistFile.Difficulty h : r.entry().difficulties()) {
                if (h.name().equals(d.difficulty()) && h.characteristic().equalsIgnoreCase(d.characteristic())) out.add(d);
            }
        }
        return out.isEmpty() ? all : out;
    }

    private final class SongsModel extends AbstractTableModel {
        private List<Row> rows = List.of();

        void setRows(List<Row> list) {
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
        public Object getValueAt(int r, int c) {
            Row row = rows.get(r);
            return switch (c) {
                case SONG -> row.song();
                case STATUS -> ctx.state().status(row.song());
                default -> row;
            };
        }
    }

    private final class CoverCell extends SongCells.PaintedCell {
        @Override
        void paintCell(Graphics2D g) {
            RankedSong s = ((Row) value).song();
            int size = getHeight() - px(12);
            Widgets.paintCover(g, ctx.covers().thumbnail(s), s.hash(), px(12), px(6), size, px(10));
        }
    }

    /** The highest star rating among the highlighted difficulties; "Unranked" for other maps. */
    private final class StarsCell extends SongCells.PaintedCell {
        @Override
        void paintCell(Graphics2D g) {
            Row r = (Row) value;
            g.setFont(Theme.font(Font.BOLD, -1));
            FontMetrics fm = g.getFontMetrics();
            int y = (getHeight() - fm.getHeight()) / 2 + fm.getAscent();
            RankedDifficulty top = null;
            for (RankedDifficulty d : highlighted(r)) if (top == null || d.stars() > top.stars()) top = d;
            if (top == null || top.stars() <= 0) {
                g.setFont(Theme.font(Font.PLAIN, -1));
                g.setColor(dimFg());
                g.drawString(top == null ? "Unranked" : "–", px(4), y);
                return;
            }
            int dot = px(8);
            g.setColor(Theme.platform(top.platform()));
            g.fillOval(px(4), (getHeight() - dot) / 2, dot, dot);
            g.setColor(fg());
            g.drawString(Format.stars(top.stars()), px(4) + dot + px(6), y);
        }
    }

    /** Your lowest accuracy on the highlighted difficulties (what there is to improve), with FC when all are. */
    private final class AccuracyCell extends SongCells.PaintedCell {
        @Override
        void paintCell(Graphics2D g) {
            Row r = (Row) value;
            PlayerScore worst = null;
            boolean allFc = true;
            int played = 0;
            for (RankedDifficulty d : highlighted(r)) {
                PlayerScore s = ctx.state().scores().score(r.song(), d);
                if (s == null) continue;
                played++;
                allFc &= s.fullCombo();
                if (s.hasAccuracy() && (worst == null || s.accuracy() < worst.accuracy())) worst = s;
            }
            g.setFont(Theme.font(Font.BOLD, -1));
            FontMetrics fm = g.getFontMetrics();
            int y = (getHeight() - fm.getHeight()) / 2 + fm.getAscent();
            if (worst == null) {
                g.setColor(dimFg());
                g.drawString(played > 0 ? "Played" : "–", px(8), y);
                return;
            }
            int dot = px(8);
            g.setColor(Theme.platform(worst.platform()));
            g.fillOval(px(4), (getHeight() - dot) / 2, dot, dot);
            int x = px(4) + dot + px(6);
            String text = Format.accuracy(worst.accuracy());
            g.setColor(fg());
            g.drawString(text, x, y);
            if (allFc) {
                Font f = Theme.font(Font.BOLD, -4);
                int w = getFontMetrics(f).stringWidth("FC") + px(8);
                int h = px(16);
                int px0 = x + fm.stringWidth(text) + px(6);
                if (px0 + w <= getWidth()) Widgets.Pill.paint(g, "FC", Theme.SUCCESS, px0, (getHeight() - h) / 2, w, h, f);
            }
        }
    }

    // ---------------------------------------------------------------- list rows and cover

    /** Cover, title, and "48 maps · 12 missing". */
    private final class PlaylistRenderer extends JComponent implements ListCellRenderer<PlaylistFile> {
        private PlaylistFile playlist;
        private boolean selected;
        private JList<?> owner;

        @Override
        public Component getListCellRendererComponent(JList<? extends PlaylistFile> l, PlaylistFile value, int index,
                                                      boolean isSelected, boolean focus) {
            playlist = value;
            selected = isSelected;
            owner = l;
            return this;
        }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = Theme.smooth((Graphics2D) g.create());
            if (selected) {
                g2.setColor(owner.getSelectionBackground());
                g2.fillRoundRect(0, 0, getWidth(), getHeight(), px(10), px(10));
            }
            int size = getHeight() - px(16);
            Widgets.paintCover(g2, library.cover(playlist), playlist.title(), px(8), px(8), size, px(10));
            int x = px(8) + size + px(12);
            int w = getWidth() - x - px(8);
            g2.setFont(Theme.font(Font.BOLD, 0));
            FontMetrics fm = g2.getFontMetrics();
            FontMetrics fm2 = g2.getFontMetrics(Theme.font(Font.PLAIN, -1));
            int top = (getHeight() - fm.getHeight() - fm2.getHeight()) / 2;
            g2.setColor(selected ? owner.getSelectionForeground() : Theme.text());
            g2.drawString(Theme.ellipsize(playlist.title(), fm, w), x, top + fm.getAscent());
            g2.setFont(Theme.font(Font.PLAIN, -1));
            g2.setColor(selected ? Theme.withAlpha(owner.getSelectionForeground(), 190) : Theme.dim());
            g2.drawString(Theme.ellipsize(summary(playlist), fm2, w), x, top + fm.getHeight() + fm2.getAscent());
            g2.dispose();
        }

        private String summary(PlaylistFile p) {
            String maps = Format.plural(p.songs().size(), "map", "maps");
            if (!ctx.state().libraryScanned() || p.songs().isEmpty()) return maps;
            int missing = 0;
            for (PlaylistFile.Song s : p.songs()) if (!ctx.state().isInstalled(s.hash())) missing++;
            return maps + "  ·  " + (missing == 0 ? "all installed" : Format.count(missing) + " missing");
        }
    }

    /** The big cover of the shown playlist. */
    private static final class CoverView extends JComponent {
        private BufferedImage image;
        private String seed = "";

        CoverView() {
            setPreferredSize(new Dimension(px(DETAIL_COVER), px(DETAIL_COVER)));
        }

        @Override
        protected void paintComponent(Graphics g) {
            int size = px(DETAIL_COVER);
            Widgets.paintCover((Graphics2D) g, image, seed, 0, 0, size, px(14));
        }
    }
}
