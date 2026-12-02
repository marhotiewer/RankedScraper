package io.github.marhotiewer.gui;

import io.github.marhotiewer.AppPaths;
import io.github.marhotiewer.BeatSaberLocator;
import io.github.marhotiewer.Platform;
import io.github.marhotiewer.PlayerApi;
import io.github.marhotiewer.PlayerProfile;
import io.github.marhotiewer.SongBatchDownloader;
import io.github.marhotiewer.SongFilter;

import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JSpinner;
import javax.swing.JTextField;
import javax.swing.SpinnerNumberModel;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.function.Consumer;

import static io.github.marhotiewer.gui.Theme.GAP;
import static io.github.marhotiewer.gui.Theme.MARGIN;
import static io.github.marhotiewer.gui.Theme.SECTION;
import static io.github.marhotiewer.gui.Theme.px;

/** Folders, download preferences, sync behaviour, appearance and the app's own data. Changes save at once. */
@SuppressWarnings("serial") // Swing components are never serialized here
final class SettingsPage extends Page {

    private final JTextField songsField = new JTextField();
    private final JTextField playlistsField = new JTextField();
    private final JLabel playlistsHint = Widgets.small(" ");
    private final JLabel parallelValue = Widgets.dim("");
    private final JComboBox<SongFilter.Scope> scope = new JComboBox<>(SongFilter.Scope.values());
    private final JSpinner minStars = new JSpinner(new SpinnerNumberModel(0.0, 0.0, Settings.NO_MAX_STARS, 0.5));
    private final JSpinner maxStars = new JSpinner(new SpinnerNumberModel(Settings.NO_MAX_STARS, 0.0, Settings.NO_MAX_STARS, 0.5));
    private final JLabel downloadSummary = Widgets.small(" ");
    private final JLabel coverUsage = Widgets.small(" ");
    private final JButton browseSongs;
    private final JButton detect;

    SettingsPage(Ctx ctx) {
        super(ctx);
        Settings s = ctx.settings();

        browseSongs = Widgets.button("Browse…", Icons.of(Icons.Kind.FOLDER, 16), () -> ctx.frame().chooseSongsFolder());
        detect = Widgets.button("Find Beat Saber", Icons.of(Icons.Kind.SEARCH, 16), this::detect);

        JPanel column = new Widgets.WidthTrackingPanel(new GridBagLayout());
        column.setBorder(Theme.pad(4, MARGIN, MARGIN, MARGIN));
        GridBagConstraints c = new GridBagConstraints();
        c.gridx = 0;
        c.weightx = 1;
        c.fill = GridBagConstraints.HORIZONTAL;
        c.anchor = GridBagConstraints.NORTH;
        c.insets = new Insets(0, 0, px(SECTION), 0);
        column.add(libraryCard(), c);
        column.add(accountsCard(), c);
        column.add(downloadsCard(s), c);
        column.add(syncCard(s), c);
        column.add(appearanceCard(s), c);
        column.add(dataCard(), c);
        c.weighty = 1;
        c.insets = new Insets(0, 0, 0, 0);
        column.add(aboutCard(), c);

        add(Widgets.scroll(column), BorderLayout.CENTER);

        ctx.state().addListener(change -> {
            if (change == AppState.Change.LIBRARY) refreshFolders();
            if (change == AppState.Change.SCORES || change == AppState.Change.JOB) refreshAccounts();
            if (change == AppState.Change.JOB) {
                boolean idle = !ctx.state().busy();
                browseSongs.setEnabled(idle);
                detect.setEnabled(idle);
            }
        });
        refreshFolders();
    }

    @Override
    String title() {
        return "Settings";
    }

    @Override
    String subtitle() {
        return "Saved automatically";
    }

    @Override
    void shown() {
        coverUsage.setText("Cover cache: " + Format.bytes(ctx.covers().diskUsage()));
    }

    // ---------------------------------------------------------------- cards

    private JComponent libraryCard() {
        // fixed column counts: a long path must not widen the field, or the form squeezes its label column
        songsField.setColumns(10);
        playlistsField.setColumns(10);
        songsField.setEditable(false);
        songsField.putClientProperty("JTextField.placeholderText", "Not chosen yet");
        playlistsField.setEditable(false);
        playlistsField.putClientProperty("JTextField.placeholderText", "Next to your songs folder");
        JButton browsePlaylists = Widgets.button("Browse…", Icons.of(Icons.Kind.FOLDER, 16), this::choosePlaylists);
        JButton autoPlaylists = Widgets.button("Automatic", null, () -> {
            ctx.settings().setPlaylistsDir(null);
            refreshFolders();
        });

        Form f = new Form();
        f.row("Songs folder", Widgets.row(GAP, songsField, browseSongs, detect),
                "Usually Beat Saber_Data/CustomLevels inside your Beat Saber folder.");
        f.row("Playlists folder", Widgets.row(GAP, playlistsField, browsePlaylists, autoPlaylists), null);
        f.hint(playlistsHint);
        return Widgets.card("Library", null, f.panel);
    }

    // ---------------------------------------------------------------- accounts

    /** One platform's row: the linked player (read-only field) and Link / Change and Remove buttons. */
    private final class AccountRow {
        final Platform platform;
        final JTextField field = new JTextField(10);
        final JButton change;
        final JButton remove;

        AccountRow(Platform platform) {
            this.platform = platform;
            field.setEditable(false);
            field.putClientProperty("JTextField.placeholderText", "Not linked");
            change = Widgets.button("Link…", Icons.of(Icons.Kind.SEARCH, 16), () -> {
                PlayerProfile p = AccountDialog.pick(ctx.frame(), platform, "");
                if (p != null) ctx.controller().linkAccount(p);
            });
            remove = Widgets.button("Remove", null, () -> ctx.controller().unlinkAccount(platform));
        }

        void refresh() {
            String id = ctx.settings().playerId(platform);
            PlayerProfile profile = ctx.state().profile(platform);
            boolean idle = !ctx.state().busy();
            if (id == null) {
                field.setText("");
                field.setToolTipText(null);
            } else if (profile != null && profile.id().equals(id)) {
                field.setText(profile.name() + "  ·  " + AccountDialog.describe(profile));
                field.setToolTipText(profile.profileUrl());
            } else {
                String name = ctx.settings().playerName(platform);
                field.setText((name.isEmpty() ? id : name) + "  ·  scores not read yet");
                field.setToolTipText(null);
            }
            field.setCaretPosition(0);
            change.setText(id == null ? "Link…" : "Change…");
            change.setEnabled(idle);
            remove.setEnabled(idle && id != null);
        }
    }

    private final java.util.List<AccountRow> accountRows = new java.util.ArrayList<>();
    private JButton steamButton;
    private JButton refreshScores;
    private final JLabel accountsHint = Widgets.small(" ");

    private JComponent accountsCard() {
        Form f = new Form();
        for (Platform p : Platform.values()) {
            AccountRow row = new AccountRow(p);
            accountRows.add(row);
            f.row(p.displayName(), Widgets.row(GAP, row.field, row.change, row.remove), null);
        }
        steamButton = Widgets.button("Use my Steam account", null, this::useSteamAccount);
        refreshScores = Widgets.button("Refresh scores", Icons.of(Icons.Kind.SYNC, 16), () -> ctx.controller().refreshScores());
        f.row("", Widgets.row(GAP, steamButton, refreshScores), null);
        f.hint(accountsHint);
        refreshAccounts();
        return Widgets.card("Accounts", null, f.panel);
    }

    private void refreshAccounts() {
        if (accountRows.isEmpty()) return; // still building the page
        accountRows.forEach(AccountRow::refresh);
        boolean idle = !ctx.state().busy();
        steamButton.setEnabled(idle);
        refreshScores.setEnabled(idle && !ctx.settings().linkedPlatforms().isEmpty());
        java.time.Instant newest = null;
        for (Platform p : Platform.values()) {
            java.time.Instant t = ctx.state().scoresFetchedAt(p);
            if (t != null && (newest == null || t.isAfter(newest))) newest = t;
        }
        accountsHint.setText(newest == null
                ? "Link your accounts to see and filter your scores. Scores are public, so no password is needed; your ScoreSaber and BeatLeader IDs can differ."
                : "Scores read " + Format.ago(newest) + ". They are read again with every sync.");
    }

    /** Looks up the Steam accounts used on this PC on both platforms and offers to link them. */
    private void useSteamAccount() {
        java.util.List<BeatSaberLocator.SteamAccount> accounts = BeatSaberLocator.steamAccounts();
        if (accounts.isEmpty()) {
            ctx.frame().toast(Toast.Kind.INFO, "No Steam account found",
                    "Steam has no signed-in accounts on this PC. Use Link… to search for your account instead.");
            return;
        }
        BeatSaberLocator.SteamAccount account = accounts.getFirst();
        if (accounts.size() > 1) {
            String[] names = accounts.stream().map(a -> (a.name().isEmpty() ? a.id() : a.name()) + "  (" + a.id() + ")").toArray(String[]::new);
            Object choice = javax.swing.JOptionPane.showInputDialog(ctx.frame(), "Which Steam account is yours?",
                    "Use my Steam account", javax.swing.JOptionPane.QUESTION_MESSAGE, null, names, names[0]);
            if (choice == null) return;
            account = accounts.get(java.util.Arrays.asList(names).indexOf(choice));
        }
        String steamId = account.id();
        steamButton.setEnabled(false);
        Thread.ofVirtual().start(() -> {
            java.util.List<PlayerProfile> found = new java.util.ArrayList<>();
            String problem = null;
            try (PlayerApi api = new PlayerApi()) {
                for (Platform p : Platform.values()) {
                    try {
                        PlayerProfile profile = api.profile(p, steamId);
                        // BeatLeader also resolves other ids; only accept the player who really has this Steam id
                        if (profile.id().equals(steamId)) found.add(profile);
                    } catch (java.io.FileNotFoundException e) {
                        // not on this platform
                    }
                }
            } catch (Exception e) {
                problem = Controller.describe(e);
            }
            String error = problem;
            javax.swing.SwingUtilities.invokeLater(() -> {
                refreshAccounts();
                if (error != null) {
                    ctx.frame().toast(Toast.Kind.ERROR, "Could not look up your account", error);
                } else if (found.isEmpty()) {
                    ctx.frame().toast(Toast.Kind.INFO, "No scores for this Steam account",
                            "Neither ScoreSaber nor BeatLeader has a player with this Steam account. Use Link… to search instead.");
                } else {
                    StringBuilder msg = new StringBuilder("Link these accounts?\n\n");
                    for (PlayerProfile p : found) msg.append(p.platform().displayName()).append(":  ").append(p.name())
                            .append("\n    ").append(AccountDialog.describe(p)).append("\n");
                    if (javax.swing.JOptionPane.showConfirmDialog(ctx.frame(), msg.toString(), "Use my Steam account",
                            javax.swing.JOptionPane.OK_CANCEL_OPTION) == javax.swing.JOptionPane.OK_OPTION) {
                        found.forEach(ctx.controller()::linkAccountQuietly);
                        ctx.controller().refreshScores();
                    }
                }
            });
        });
    }

    private JComponent downloadsCard(Settings s) {
        // 1..8 as one segmented row (a slider would inset its track by half the thumb width)
        String[] counts = new String[SongBatchDownloader.MAX_PARALLEL];
        for (int n = 1; n <= counts.length; n++) counts[n - 1] = String.valueOf(n);
        Widgets.Segmented parallel = new Widgets.Segmented(counts, s.parallel() - 1, 36, i -> {
            s.setParallel(i + 1);
            parallelValue.setText((i + 1) + " at a time");
        });
        parallelValue.setText(s.parallel() + " at a time");

        SongFilter f0 = s.downloadFilter();
        scope.setSelectedItem(f0.scope());
        minStars.setValue(f0.minStars());
        maxStars.setValue(f0.maxStars() == Double.POSITIVE_INFINITY ? Settings.NO_MAX_STARS : f0.maxStars());
        Runnable save = () -> {
            double min = ((Number) minStars.getValue()).doubleValue();
            double max = ((Number) maxStars.getValue()).doubleValue();
            if (min > max) { // keep the range valid as you type
                maxStars.setValue(min);
                max = min;
            }
            s.setDownloadFilter((SongFilter.Scope) scope.getSelectedItem(), min, max);
            updateDownloadSummary();
            ctx.frame().settingsChanged();
        };
        scope.addActionListener(e -> save.run());
        minStars.addChangeListener(e -> save.run());
        maxStars.addChangeListener(e -> save.run());
        for (JSpinner sp : new JSpinner[]{minStars, maxStars}) {
            ((JSpinner.DefaultEditor) sp.getEditor()).getTextField().setColumns(4);
            sp.setMaximumSize(sp.getPreferredSize()); // don't stretch across the row
        }
        scope.setMaximumSize(scope.getPreferredSize());
        updateDownloadSummary();

        Form f = new Form();
        f.row("Parallel downloads", Widgets.row(SECTION, parallel, parallelValue),
                "More is faster on a fast connection. BeatSaver handles a few at once easily.");
        f.row("Download missing maps", Widgets.row(0, scope), "\u201cRanked on\u201d includes maps ranked on both platforms, \u201cOnly on\u201d leaves those out.");
        f.row("Star rating", Widgets.row(GAP, minStars, Widgets.dim("to"), maxStars, Widgets.dim("★  (20 = no limit)")), null);
        f.hint(downloadSummary);
        return Widgets.card("Downloads", null, f.panel);
    }

    private void updateDownloadSummary() {
        AppState state = ctx.state();
        if (!state.hasSongs()) {
            downloadSummary.setText("Sync once to see how many maps this matches.");
            return;
        }
        SongFilter f = ctx.settings().downloadFilter();
        long matching = state.songs().stream().filter(f).count();
        downloadSummary.setText("Matches " + Format.count(matching) + " of " + Format.plural(state.songs().size(), "ranked map", "ranked maps")
                + (state.libraryScanned() ? " · " + Format.count(state.missing(f).size()) + " missing" : ""));
    }

    private JComponent syncCard(Settings s) {
        JCheckBox autoSync = flush(new JCheckBox("Sync the ranked lists at startup when they are more than 12 hours old", s.autoSync()));
        autoSync.addActionListener(e -> s.setAutoSync(autoSync.isSelected()));
        JCheckBox autoPlaylist = flush(new JCheckBox("Keep an \"All ranked\" playlist up to date in the Playlists folder", s.autoPlaylist()));
        autoPlaylist.addActionListener(e -> {
            s.setAutoPlaylist(autoPlaylist.isSelected());
            if (autoPlaylist.isSelected() && ctx.controller().playlistsDir() == null) {
                ctx.frame().toast(Toast.Kind.WARNING, "No Playlists folder",
                        "Choose a Playlists folder above; your songs folder is not inside a Beat Saber install.");
            }
        });
        JPanel body = Widgets.column(GAP, autoSync, autoPlaylist,
                Widgets.small("The playlist is written as \"" + Controller.PLAYLIST_FILE + "\" after every sync and download."));
        return Widgets.card("Sync", null, body);
    }

    private JComponent appearanceCard(Settings s) {
        // the same Light / Dark switch style as in the sidebar, kept in sync with it
        Settings.Theme[] themes = {Settings.Theme.LIGHT, Settings.Theme.DARK};
        Widgets.Segmented theme = new Widgets.Segmented(new String[]{"Light", "Dark"},
                s.theme() == Settings.Theme.LIGHT ? 0 : 1, 72, i -> App.applyTheme(themes[i], s.accent()));
        ctx.frame().onThemeChange(() -> theme.setSelected(s.theme() == Settings.Theme.LIGHT ? 0 : 1));

        // swatches exactly as tall as the switch above, so both rows have the same height and left edge
        int size = theme.getPreferredSize().height;
        JPanel swatches = Widgets.transparent(null);
        swatches.setLayout(new javax.swing.BoxLayout(swatches, javax.swing.BoxLayout.X_AXIS));
        for (Settings.Accent a : Settings.Accent.values()) {
            if (swatches.getComponentCount() > 0) swatches.add(javax.swing.Box.createHorizontalStrut(px(GAP)));
            swatches.add(new Swatch(a, s, size, accent -> App.applyTheme(s.theme(), accent)));
        }

        Form f = new Form();
        f.row("Theme", Widgets.row(0, theme), null);
        f.row("Accent color", swatches, null);
        return Widgets.card("Appearance", null, f.panel);
    }

    private JComponent dataCard() {
        Path dir = AppPaths.dataDir();
        JTextField path = new JTextField(dir.toString(), 10);
        path.setEditable(false);
        JButton open = Widgets.button("Open", Icons.of(Icons.Kind.FOLDER, 16), () -> {
            try {
                Files.createDirectories(dir);
                SongActions.openFolder(ctx, dir);
            } catch (IOException e) {
                ctx.frame().toast(Toast.Kind.ERROR, "Could not open the folder", e.getMessage());
            }
        });
        JButton clearCovers = Widgets.button("Clear cover cache", null, () -> {
            try {
                ctx.covers().clear();
                shown();
                ctx.frame().toast(Toast.Kind.SUCCESS, "Cover cache cleared", "Covers download again when needed.");
            } catch (IOException e) {
                ctx.frame().toast(Toast.Kind.ERROR, "Could not clear the cover cache", e.getMessage());
            }
        });
        JButton clearHashes = Widgets.button("Rescan from scratch", null, () -> {
            if (ctx.state().busy()) return;
            ctx.controller().forgetHashes();
            ctx.controller().scan();
        });

        Form f = new Form();
        f.row("Data folder", Widgets.row(GAP, path, open), "The saved ranked list, the hash cache and cover thumbnails.");
        f.row("", Widgets.row(GAP, clearCovers, clearHashes, coverUsage), null);
        return Widgets.card("App data", null, f.panel);
    }

    private JComponent aboutCard() {
        JLabel version = Widgets.dim("RankedScraper " + AppPaths.version() + " · Java " + Runtime.version().feature());
        JButton github = Widgets.flat("Project on GitHub", Icons.of(Icons.Kind.LINK, 14),
                () -> SongActions.browse(ctx, "https://github.com/marhotiewer/RankedScraper"));
        return Widgets.card("About", github, Widgets.column(GAP, version));
    }

    // ---------------------------------------------------------------- actions

    private void refreshFolders() {
        Path songs = ctx.state().songsDir();
        songsField.setText(songs == null ? "" : songs.toString());
        Path chosen = ctx.settings().playlistsDir();
        playlistsField.setText(chosen == null ? "" : chosen.toString());
        Path effective = ctx.controller().playlistsDir();
        playlistsHint.setText(effective == null
                ? "No Playlists folder: your songs folder is not inside a Beat Saber install. Choose one to use playlists."
                : (chosen == null ? "Automatic: " : "Playlists are saved to ") + effective);
        updateDownloadSummary();
    }

    private void choosePlaylists() {
        Path chosen = MainFrame.chooseFolder(ctx.frame(), "Choose your Playlists folder", ctx.controller().playlistsDir());
        if (chosen != null) {
            ctx.settings().setPlaylistsDir(chosen);
            refreshFolders();
        }
    }

    private void detect() {
        List<Path> found = BeatSaberLocator.findSongFolders();
        if (found.isEmpty()) {
            ctx.frame().toast(Toast.Kind.WARNING, "Beat Saber not found",
                    "No Steam or Oculus install was found. Choose your CustomLevels folder with Browse.");
            return;
        }
        Path pick = found.getFirst();
        if (found.size() > 1) {
            Object choice = javax.swing.JOptionPane.showInputDialog(ctx.frame(), "Several Beat Saber installs were found:",
                    "Find Beat Saber", javax.swing.JOptionPane.QUESTION_MESSAGE, null, found.toArray(), pick);
            if (choice == null) return;
            pick = (Path) choice;
        }
        ctx.controller().setSongsDir(pick);
        ctx.frame().toast(Toast.Kind.SUCCESS, "Beat Saber found", pick.toString());
    }

    /** No margin around a check box, so its box lines up with the text above it. */
    private static <T extends javax.swing.AbstractButton> T flush(T b) {
        b.setMargin(new java.awt.Insets(0, 0, 0, 0));
        return b;
    }

    // ---------------------------------------------------------------- form layout

    /** Label column on the left, control and optional hint on the right. */
    private static final class Form {
        final JPanel panel = Widgets.transparent(new GridBagLayout());
        private int row;

        void row(String label, JComponent control, String hint) {
            GridBagConstraints c = new GridBagConstraints();
            c.gridy = row++;
            c.gridx = 0;
            c.anchor = GridBagConstraints.WEST;
            c.insets = new Insets(px(6), 0, px(6), px(SECTION + 8));
            JLabel l = new JLabel(label);
            Dimension size = new Dimension(px(170), l.getPreferredSize().height); // same label column in every card
            l.setPreferredSize(size);
            l.setMinimumSize(size);
            panel.add(l, c);
            c.gridx = 1;
            c.weightx = 1;
            c.fill = GridBagConstraints.HORIZONTAL;
            c.insets = new Insets(px(6), 0, px(6), 0);
            panel.add(control, c);
            if (hint != null) hint(Widgets.small(hint));
        }

        void hint(JLabel hint) {
            GridBagConstraints c = new GridBagConstraints();
            c.gridy = row++;
            c.gridx = 1;
            c.weightx = 1;
            c.fill = GridBagConstraints.HORIZONTAL;
            c.insets = new Insets(0, 0, px(4), 0);
            panel.add(hint, c);
        }
    }

    /**
     * A round accent color button that fills its whole square, so every swatch has the same size and
     * edges. The current one shows a ring cut into the circle, never a bigger outline that would
     * change its size or push its neighbours.
     */
    private static final class Swatch extends JComponent {
        private final Settings.Accent accent;
        private final Settings settings;
        private boolean hover;

        Swatch(Settings.Accent accent, Settings settings, int size, Consumer<Settings.Accent> onPick) {
            this.accent = accent;
            this.settings = settings;
            Dimension d = new Dimension(size, size);
            setPreferredSize(d);
            setMaximumSize(d);
            setMinimumSize(d);
            setToolTipText(accent.label);
            setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            addMouseListener(new MouseAdapter() {
                @Override
                public void mouseClicked(MouseEvent e) {
                    onPick.accept(accent);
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
            float d = Math.min(getWidth(), getHeight());
            Color color = new Color(accent.rgb);
            g2.setColor(hover && settings.accent() != accent ? Theme.mix(color, Color.WHITE, 0.15) : color);
            g2.fill(new java.awt.geom.Ellipse2D.Float(0, 0, d, d));
            if (settings.accent() == accent) { // a ring in the card's color, cut into the circle
                float stroke = px(2f);
                float inset = px(3f) + stroke / 2;
                g2.setColor(Theme.card());
                g2.setStroke(new java.awt.BasicStroke(stroke));
                g2.draw(new java.awt.geom.Ellipse2D.Float(inset, inset, d - 2 * inset, d - 2 * inset));
            }
            g2.dispose();
        }
    }
}
