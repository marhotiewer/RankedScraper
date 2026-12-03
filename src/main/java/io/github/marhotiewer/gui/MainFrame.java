package io.github.marhotiewer.gui;

import com.formdev.flatlaf.util.SystemFileChooser;
import io.github.marhotiewer.AppPaths;
import io.github.marhotiewer.RankedSong;

import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JProgressBar;
import javax.swing.Timer;
import java.awt.BorderLayout;
import java.awt.CardLayout;
import java.awt.Color;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Frame;
import java.awt.GradientPaint;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.GraphicsEnvironment;
import java.awt.Rectangle;
import java.awt.Taskbar;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.IntSupplier;

import static io.github.marhotiewer.gui.Theme.GAP;
import static io.github.marhotiewer.gui.Theme.MARGIN;
import static io.github.marhotiewer.gui.Theme.SECTION;
import static io.github.marhotiewer.gui.Theme.px;

/**
 * The main window: a sidebar to switch pages, a header with the page title and the main
 * actions, the page itself, and a status bar showing the running job.
 */
@SuppressWarnings("serial") // Swing components are never serialized here
final class MainFrame extends JFrame {

    private final Settings settings;
    private final AppState state = new AppState();
    private final ActivityLog log = new ActivityLog();
    private final Controller controller;
    private final CoverCache covers;
    private final PlaylistLibrary playlists;
    private final Ctx ctx;

    private final List<Page> pages = new ArrayList<>();
    private final List<NavItem> navItems = new ArrayList<>();
    private final CardLayout pageCards = new CardLayout();
    private final JPanel pageHost = Widgets.transparent(pageCards);
    private int current = -1;

    private final JLabel pageTitle = new JLabel();
    private final JLabel pageSubtitle = Widgets.dim("");
    private final JButton syncButton;
    private final JButton mainButton;

    private final JLabel statusLeft = new JLabel();
    private final JLabel statusRight = Widgets.small("");
    private final JProgressBar progress = new JProgressBar();
    private final FolderChip folderChip = new FolderChip();

    private final Toast.Host toasts;
    private final List<Runnable> themeListeners = new CopyOnWriteArrayList<>();
    private final Timer clock = new Timer(30_000, e -> refreshStatus()); // keeps "synced 5 minutes ago" current

    MainFrame(Settings settings) {
        super("RankedScraper");
        this.settings = settings;
        toasts = new Toast.Host(getLayeredPane());
        controller = new Controller(state, settings, log, this::toast);
        covers = new CoverCache(state::folderOf);
        playlists = new PlaylistLibrary(controller::playlistsDir);
        ctx = new Ctx(state, settings, controller, covers, playlists, log, this);

        setIconImages(List.of(appIcon(16), appIcon(32), appIcon(64), appIcon(128)));
        setDefaultCloseOperation(DO_NOTHING_ON_CLOSE);
        addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosing(WindowEvent e) {
                close();
            }
        });

        syncButton = Widgets.button("Sync", Icons.of(Icons.Kind.SYNC, 16), controller::sync);
        syncButton.setToolTipText("Fetch the latest ranked lists from ScoreSaber and BeatLeader, and your scores");
        mainButton = Widgets.primary("Update all", Icons.of(Icons.Kind.DOWNLOAD, 16, Color.WHITE), this::mainAction);

        pages.add(new OverviewPage(ctx));
        pages.add(new BrowsePage(ctx));
        pages.add(new PlaylistsPage(ctx));
        pages.add(new DownloadsPage(ctx));
        pages.add(new ActivityPage(ctx));
        pages.add(new SettingsPage(ctx));
        for (int i = 0; i < pages.size(); i++) pageHost.add(pages.get(i), String.valueOf(i));

        setContentPane(buildContent());
        // nothing has keyboard focus at start, so no button shows a focus ring until you press Tab
        getContentPane().setFocusable(true);
        addWindowListener(new WindowAdapter() {
            @Override
            public void windowOpened(WindowEvent e) {
                getContentPane().requestFocusInWindow();
            }
        });

        state.addListener(change -> {
            refreshStatus();
            if (change == AppState.Change.JOB) updateTaskbar();
            // a finished job may have written the "All ranked" playlist
            if (change == AppState.Change.JOB && state.job() == null) playlists.refresh();
        });

        setMinimumSize(new Dimension(px(1000), px(640)));
        restoreBounds();
        showPage(0);
        refreshStatus();
        clock.start();
    }

    /** Loads the saved data and starts the first scan. Call once the window is visible. */
    void start() {
        controller.start();
        if (settings.songsDir() == null && state.songsDir() == null) { // a first start: not when the folder is just missing
            toast(Toast.Kind.INFO, "Welcome!", "Choose your Beat Saber songs folder to get started.");
        }
    }

    // ---------------------------------------------------------------- layout

    private JPanel buildContent() {
        JPanel sidebar = new Sidebar();

        pageTitle.setFont(Theme.font(Font.BOLD, 11));
        JPanel titles = Widgets.column(2, pageTitle, pageSubtitle);
        JPanel header = Widgets.transparent(new BorderLayout(px(SECTION), 0));
        header.setBorder(Theme.pad(MARGIN, MARGIN, SECTION, MARGIN));
        header.add(titles, BorderLayout.CENTER);
        header.add(Widgets.centered(Widgets.row(GAP, syncButton, mainButton)), BorderLayout.EAST);

        JPanel main = Widgets.transparent(new BorderLayout());
        main.add(header, BorderLayout.NORTH);
        main.add(pageHost, BorderLayout.CENTER);
        main.add(statusBar(), BorderLayout.SOUTH);

        JPanel root = new JPanel(new BorderLayout());
        root.add(sidebar, BorderLayout.WEST);
        root.add(main, BorderLayout.CENTER);
        return root;
    }

    private JComponent statusBar() {
        progress.setPreferredSize(new Dimension(px(220), px(6)));
        progress.setVisible(false);
        statusLeft.setFont(Theme.font(Font.PLAIN, -1));
        JPanel left = Widgets.row(SECTION, statusLeft, progress);
        JPanel bar = new JPanel(new BorderLayout(px(SECTION), 0)) {
            @Override
            protected void paintComponent(Graphics g) {
                g.setColor(Theme.sidebar());
                g.fillRect(0, 0, getWidth(), getHeight());
                g.setColor(Theme.border());
                g.drawLine(0, 0, getWidth(), 0);
            }
        };
        bar.setBorder(Theme.pad(7, MARGIN, 7, MARGIN));
        bar.add(left, BorderLayout.WEST);
        bar.add(statusRight, BorderLayout.EAST);
        return bar;
    }

    // ---------------------------------------------------------------- pages

    void showPage(int index) {
        if (index < 0 || index >= pages.size()) return;
        current = index;
        Page page = pages.get(index);
        pageCards.show(pageHost, String.valueOf(index));
        pageTitle.setText(page.title());
        pageSubtitle.setText(page.subtitle());
        for (NavItem n : navItems) n.repaint();
        page.shown();
    }

    /** Shows the page of this type. */
    void showPage(Class<? extends Page> type) {
        for (int i = 0; i < pages.size(); i++) if (type.isInstance(pages.get(i))) showPage(i);
    }

    void showDetails(RankedSong song) {
        new SongDetailsDialog(ctx, song).setVisible(true);
    }

    /** An unexpected error somewhere in the app: shown in the Activity log instead of only on a console. */
    void reportUnexpected(Throwable e) {
        log.error("Unexpected error: " + Controller.describe(e));
    }

    void toast(Toast.Kind kind, String title, String message) {
        toasts.show(kind, title, message);
    }

    /** The download settings changed: counts on other pages may differ. */
    void settingsChanged() {
        refreshStatus();
        for (Page p : pages) if (p instanceof OverviewPage) p.shown();
    }

    void onThemeChange(Runnable r) {
        themeListeners.add(r);
    }

    /** Called by {@link App} after the theme or accent changed. */
    void themeChanged() {
        Widgets.restylePrimary(mainButton);
        themeListeners.forEach(Runnable::run);
        refreshStatus();
        repaint();
    }

    void chooseSongsFolder() {
        if (controller.busy()) {
            toast(Toast.Kind.INFO, "One moment", "Wait for the running job to finish, or cancel it.");
            return;
        }
        Path chosen = chooseFolder(this, "Choose your songs folder (Beat Saber_Data/CustomLevels)", state.songsDir());
        if (chosen != null) controller.setSongsDir(chosen);
    }

    /** Lets the user pick the Playlists folder, then reads it. */
    void choosePlaylistsFolder() {
        Path chosen = chooseFolder(this, "Choose your Playlists folder", controller.playlistsDir());
        if (chosen != null) {
            settings.setPlaylistsDir(chosen);
            playlists.refresh();
        }
    }

    /**
     * Shows the operating system's own folder picker (the modern Explorer dialog on Windows, Finder on
     * macOS, GTK on Linux). FlatLaf falls back to the Swing chooser where no native dialog is available.
     *
     * @return the chosen folder, or null if cancelled
     */
    static Path chooseFolder(java.awt.Component parent, String title, Path start) {
        SystemFileChooser chooser = new SystemFileChooser();
        chooser.setDialogTitle(title);
        chooser.setFileSelectionMode(SystemFileChooser.DIRECTORIES_ONLY);
        if (start != null && Files.isDirectory(start)) chooser.setCurrentDirectory(start.toFile());
        if (chooser.showOpenDialog(parent) != SystemFileChooser.APPROVE_OPTION || chooser.getSelectedFile() == null) return null;
        return chooser.getSelectedFile().toPath().toAbsolutePath().normalize();
    }

    // ---------------------------------------------------------------- actions

    private void mainAction() {
        if (controller.busy()) {
            controller.cancel();
        } else if (state.songsDir() == null) {
            chooseSongsFolder();
        } else {
            controller.updateEverything();
        }
    }

    private void close() {
        saveBounds();
        controller.shutdown();
        dispose();
        System.exit(0);
    }

    // ---------------------------------------------------------------- status

    private void refreshStatus() {
        AppState.Job job = state.job();
        boolean busy = job != null;

        mainButton.setText(busy ? "Cancel" : state.songsDir() == null ? "Choose folder" : "Update all");
        mainButton.setIcon(Icons.of(busy ? Icons.Kind.CANCEL : state.songsDir() == null ? Icons.Kind.FOLDER : Icons.Kind.DOWNLOAD,
                16, Color.WHITE));
        mainButton.setToolTipText(busy ? "Stop the running job"
                : state.songsDir() == null ? "Choose your Beat Saber songs folder"
                : "Sync if the list is older than 12 hours, scan your folder and download every missing map you want");
        Widgets.restylePrimary(mainButton);
        syncButton.setEnabled(!busy);

        if (busy) {
            statusLeft.setIcon(null);
            statusLeft.setText(job.title() + (job.detail().isEmpty() ? "" : "  ·  " + job.detail()));
            progress.setVisible(true);
            progress.setIndeterminate(job.indeterminate());
            if (!job.indeterminate()) {
                progress.setMaximum(Math.max(1, job.total()));
                progress.setValue(Math.min(job.done(), job.total()));
            }
        } else {
            progress.setVisible(false);
            progress.setIndeterminate(false);
            statusLeft.setIcon(Icons.of(Icons.Kind.CHECK, 14, Theme.SUCCESS));
            statusLeft.setText("Ready");
        }
        statusRight.setText(!state.hasSongs() ? "Not synced yet"
                : Format.plural(state.songs().size(), "ranked map", "ranked maps") + "  ·  synced " + Format.ago(state.fetchedAt()));
        folderChip.repaint();
        for (NavItem n : navItems) n.repaint();
    }

    /** Shows progress on the Windows taskbar button / macOS dock icon where supported. */
    private void updateTaskbar() {
        try {
            if (!Taskbar.isTaskbarSupported()) return;
            Taskbar tb = Taskbar.getTaskbar();
            AppState.Job job = state.job();
            if (tb.isSupported(Taskbar.Feature.PROGRESS_STATE_WINDOW)) {
                tb.setWindowProgressState(this, job == null ? Taskbar.State.OFF
                        : job.indeterminate() ? Taskbar.State.INDETERMINATE : Taskbar.State.NORMAL);
            }
            if (job != null && !job.indeterminate() && tb.isSupported(Taskbar.Feature.PROGRESS_VALUE_WINDOW)) {
                tb.setWindowProgressValue(this, (int) (100L * job.done() / Math.max(1, job.total())));
            }
        } catch (RuntimeException ignored) {
            // purely cosmetic
        }
    }

    // ---------------------------------------------------------------- window bounds

    private void restoreBounds() {
        Rectangle saved = settings.windowBounds();
        Rectangle screen = GraphicsEnvironment.getLocalGraphicsEnvironment().getMaximumWindowBounds();
        if (saved != null && mostlyOnScreen(saved)) {
            setBounds(saved);
        } else {
            setSize(Math.min(px(1280), screen.width), Math.min(px(820), screen.height));
            setLocationRelativeTo(null);
        }
        if (settings.maximized()) setExtendedState(getExtendedState() | Frame.MAXIMIZED_BOTH);
    }

    /** True if a good part of the window (at least 400 × 200) is on one of the screens. */
    private static boolean mostlyOnScreen(Rectangle r) {
        for (java.awt.GraphicsDevice d : GraphicsEnvironment.getLocalGraphicsEnvironment().getScreenDevices()) {
            Rectangle visible = r.intersection(d.getDefaultConfiguration().getBounds());
            if (visible.width >= px(400) && visible.height >= px(200)) return true;
        }
        return false;
    }

    private void saveBounds() {
        boolean maximized = (getExtendedState() & Frame.MAXIMIZED_BOTH) != 0;
        if (!maximized) settings.setWindowBounds(getBounds(), false);
        else settings.setWindowBounds(settings.windowBounds() != null ? settings.windowBounds() : getBounds(), true);
    }

    // ---------------------------------------------------------------- app icon

    /** The app icon: a gradient tile with a star, drawn at the given size. */
    static BufferedImage appIcon(int size) {
        BufferedImage img = new BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = Theme.smooth(img.createGraphics());
        paintLogo(g, 0, 0, size, new Color(0x8B5CF6));
        g.dispose();
        return img;
    }

    static void paintLogo(Graphics2D g, int x, int y, int size, Color accent) {
        g.setPaint(new GradientPaint(x, y, accent, x + size, y + size, Theme.mix(accent, new Color(0x0E7490), 0.75)));
        g.fillRoundRect(x, y, size, size, size * 9 / 20, size * 9 / 20);
        g.setColor(new Color(0xFFD45C));
        g.fill(Icons.star(x + size / 2.0, y + size * 0.53, size * 0.33, size * 0.145));
    }

    // ---------------------------------------------------------------- sidebar

    private final class Sidebar extends JPanel {
        Sidebar() {
            super(new BorderLayout());
            setPreferredSize(new Dimension(px(232), 10));
            setBorder(Theme.pad(MARGIN, 14, SECTION, 14));

            JPanel brand = new JPanel() {
                @Override
                protected void paintComponent(Graphics g) {
                    Graphics2D g2 = Theme.smooth((Graphics2D) g.create());
                    int s = px(36);
                    paintLogo(g2, px(6), (getHeight() - s) / 2, s, Theme.accent());
                    int tx = px(6) + s + px(12);
                    g2.setFont(Theme.font(Font.BOLD, 3));
                    FontMetrics fm = g2.getFontMetrics();
                    g2.setColor(Theme.text());
                    int top = (getHeight() - fm.getHeight() - px(14)) / 2;
                    g2.drawString("RankedScraper", tx, top + fm.getAscent());
                    g2.setFont(Theme.font(Font.PLAIN, -2));
                    g2.setColor(Theme.dim());
                    g2.drawString("Version " + AppPaths.version(), tx, top + fm.getHeight() + g2.getFontMetrics().getAscent());
                    g2.dispose();
                }
            };
            brand.setOpaque(false);
            brand.setPreferredSize(new Dimension(10, px(48)));

            JPanel nav = Widgets.transparent(null);
            nav.setLayout(new javax.swing.BoxLayout(nav, javax.swing.BoxLayout.Y_AXIS));
            nav.setBorder(Theme.pad(MARGIN, 0, 0, 0));
            addNav(nav, 0, Icons.Kind.OVERVIEW, () -> 0);
            addNav(nav, 1, Icons.Kind.BROWSE, () -> 0);
            addNav(nav, 2, Icons.Kind.PLAYLIST, () -> 0);
            addNav(nav, 3, Icons.Kind.DOWNLOAD, () -> state.batch() != null
                    ? state.batch().total() - state.batchDone() : 0);
            addNav(nav, 4, Icons.Kind.ACTIVITY, () -> 0);
            addNav(nav, 5, Icons.Kind.SETTINGS, () -> 0);

            // folder card and theme switch share the sidebar's width, so their edges line up
            JPanel bottom = Widgets.transparent(new BorderLayout(0, px(GAP)));
            bottom.add(folderChip, BorderLayout.CENTER);
            bottom.add(new ThemeSwitch(), BorderLayout.SOUTH);

            add(brand, BorderLayout.NORTH);
            add(nav, BorderLayout.CENTER);
            add(bottom, BorderLayout.SOUTH);
        }

        private void addNav(JPanel nav, int index, Icons.Kind icon, IntSupplier badge) {
            NavItem item = new NavItem(index, icon, badge);
            navItems.add(item);
            item.setAlignmentX(LEFT_ALIGNMENT);
            nav.add(item);
            nav.add(javax.swing.Box.createVerticalStrut(px(4)));
        }

        @Override
        protected void paintComponent(Graphics g) {
            g.setColor(Theme.sidebar());
            g.fillRect(0, 0, getWidth(), getHeight());
            g.setColor(Theme.border());
            g.drawLine(getWidth() - 1, 0, getWidth() - 1, getHeight());
        }
    }

    /** A sidebar entry: icon, page name and an optional count badge. */
    private final class NavItem extends JComponent {
        private final int index;
        private final Icons.Kind icon;
        private final IntSupplier badge;
        private boolean hover;

        NavItem(int index, Icons.Kind icon, IntSupplier badge) {
            this.index = index;
            this.icon = icon;
            this.badge = badge;
            Dimension d = new Dimension(Integer.MAX_VALUE, px(40));
            setMaximumSize(d);
            setPreferredSize(new Dimension(px(200), px(40)));
            setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            addMouseListener(new MouseAdapter() {
                @Override
                public void mousePressed(MouseEvent e) {
                    showPage(index);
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
            boolean selected = current == index;
            int w = getWidth();
            int h = getHeight();
            int arc = px(12);
            if (selected) {
                g2.setColor(Theme.withAlpha(Theme.accent(), Theme.isDark() ? 52 : 36));
                g2.fillRoundRect(0, 0, w, h, arc, arc);
                g2.setColor(Theme.accent());
                g2.fillRoundRect(0, px(10), px(4), h - px(20), px(4), px(4));
            } else if (hover) {
                g2.setColor(Theme.cardHover());
                g2.fillRoundRect(0, 0, w, h, arc, arc);
            }
            Color fg = selected ? (Theme.isDark() ? Color.WHITE : Theme.mix(Theme.accent(), Color.BLACK, 0.35)) : Theme.text();
            Icons.of(icon, 18, selected ? Theme.accent() : Theme.dim()).paintIcon(this, g2, px(14), (h - px(18)) / 2);
            g2.setFont(Theme.font(selected ? Font.BOLD : Font.PLAIN, 1));
            FontMetrics fm = g2.getFontMetrics();
            g2.setColor(fg);
            g2.drawString(pages.get(index).title(), px(14 + 18 + 12), (h - fm.getHeight()) / 2 + fm.getAscent());

            int count = badge.getAsInt();
            if (count > 0) {
                String text = count > 999 ? "999+" : String.valueOf(count);
                g2.setFont(Theme.font(Font.BOLD, -3));
                FontMetrics bfm = g2.getFontMetrics();
                int bw = Math.max(px(20), bfm.stringWidth(text) + px(12));
                int bh = px(20);
                int bx = w - bw - px(10);
                int by = (h - bh) / 2;
                g2.setColor(Theme.accent());
                g2.fillRoundRect(bx, by, bw, bh, bh, bh);
                g2.setColor(Color.WHITE);
                Theme.drawCentered(g2, text, bx, by, bw, bh);
            }
            g2.dispose();
        }
    }

    /**
     * A two-part Light / Dark switch in the style of the folder card above it: same width,
     * corners and border, with the current theme highlighted like the selected page.
     */
    private final class ThemeSwitch extends JComponent {
        private int hover = -1; // 0 light, 1 dark

        ThemeSwitch() {
            setToolTipText(""); // registers for tooltips; the text comes from getToolTipText()
            setPreferredSize(new Dimension(px(200), px(38)));
            setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            MouseAdapter mouse = new MouseAdapter() {
                @Override
                public void mouseClicked(MouseEvent e) {
                    Settings.Theme pick = half(e) == 0 ? Settings.Theme.LIGHT : Settings.Theme.DARK;
                    if (pick != settings.theme()) App.applyTheme(pick, settings.accent());
                }

                @Override
                public void mouseMoved(MouseEvent e) {
                    if (half(e) != hover) {
                        hover = half(e);
                        repaint();
                    }
                }

                @Override
                public void mouseExited(MouseEvent e) {
                    hover = -1;
                    repaint();
                }
            };
            addMouseListener(mouse);
            addMouseMotionListener(mouse);
        }

        private int half(MouseEvent e) {
            return e.getX() < getWidth() / 2 ? 0 : 1;
        }

        @Override
        public String getToolTipText() {
            return "Light or dark theme";
        }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = Theme.smooth((Graphics2D) g.create());
            int w = getWidth();
            int h = getHeight();
            int arc = px(12);
            g2.setColor(Theme.card());
            g2.fillRoundRect(0, 0, w, h, arc, arc);
            g2.setColor(Theme.border());
            g2.drawRoundRect(0, 0, w - 1, h - 1, arc, arc);

            int selected = settings.theme() == Settings.Theme.LIGHT ? 0 : 1;
            int inset = px(3);
            int half = (w - 2 * inset) / 2;
            String[] labels = {"Light", "Dark"};
            Icons.Kind[] icons = {Icons.Kind.SUN, Icons.Kind.MOON};
            g2.setFont(Theme.font(Font.BOLD, -1));
            FontMetrics fm = g2.getFontMetrics();
            int icon = px(16);
            int gap = px(6);
            for (int i = 0; i < 2; i++) {
                int x = inset + i * half;
                int segW = i == 0 ? half : w - 2 * inset - half;
                if (i == selected) {
                    g2.setColor(Theme.withAlpha(Theme.accent(), Theme.isDark() ? 52 : 36));
                    g2.fillRoundRect(x, inset, segW, h - 2 * inset, arc - inset, arc - inset);
                } else if (i == hover) {
                    g2.setColor(Theme.cardHover());
                    g2.fillRoundRect(x, inset, segW, h - 2 * inset, arc - inset, arc - inset);
                }
                Color fg = i == selected ? Theme.accent() : Theme.dim();
                int contentW = icon + gap + fm.stringWidth(labels[i]);
                int cx = x + (segW - contentW) / 2; // icon and label centered as one unit
                Icons.of(icons[i], 16, fg).paintIcon(this, g2, cx, (h - icon) / 2);
                g2.setColor(i == selected ? (Theme.isDark() ? Color.WHITE : Theme.mix(Theme.accent(), Color.BLACK, 0.35)) : Theme.dim());
                g2.drawString(labels[i], cx + icon + gap, (h - fm.getHeight()) / 2 + fm.getAscent());
            }
            g2.dispose();
        }
    }

    /** The songs folder at the bottom of the sidebar; click to change it. */
    private final class FolderChip extends JComponent {
        private boolean hover;

        FolderChip() {
            setToolTipText(""); // registers for tooltips; the text comes from getToolTipText()
            setPreferredSize(new Dimension(px(200), px(56)));
            setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            addMouseListener(new MouseAdapter() {
                @Override
                public void mouseClicked(MouseEvent e) {
                    chooseSongsFolder();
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
        public String getToolTipText() {
            Path dir = state.songsDir();
            return dir == null ? "Choose your songs folder" : dir + " (click to change)";
        }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = Theme.smooth((Graphics2D) g.create());
            int arc = px(12);
            g2.setColor(hover ? Theme.cardHover() : Theme.card());
            g2.fillRoundRect(0, 0, getWidth(), getHeight(), arc, arc);
            g2.setColor(Theme.border());
            g2.drawRoundRect(0, 0, getWidth() - 1, getHeight() - 1, arc, arc);
            Icons.of(Icons.Kind.FOLDER, 18, Theme.accent()).paintIcon(this, g2, px(12), (getHeight() - px(18)) / 2);

            Path dir = state.songsDir();
            int x = px(12 + 18 + 10);
            int w = getWidth() - x - px(10);
            g2.setFont(Theme.font(Font.BOLD, -1));
            FontMetrics fm = g2.getFontMetrics();
            g2.setFont(Theme.font(Font.PLAIN, -2));
            FontMetrics fm2 = g2.getFontMetrics();
            int top = (getHeight() - fm.getHeight() - fm2.getHeight()) / 2;
            String name = dir == null ? "No songs folder" : dir.getFileName() == null ? dir.toString() : dir.getFileName().toString();
            String sub = dir == null ? "Click to choose"
                    : state.libraryScanned() ? Format.plural(state.librarySize(), "song", "songs")
                    : state.busy() ? "Scanning…" : "Not scanned";
            g2.setFont(Theme.font(Font.BOLD, -1));
            g2.setColor(Theme.text());
            g2.drawString(Theme.ellipsize(name, fm, w), x, top + fm.getAscent());
            g2.setFont(Theme.font(Font.PLAIN, -2));
            g2.setColor(Theme.dim());
            g2.drawString(Theme.ellipsize(sub, fm2, w), x, top + fm.getHeight() + fm2.getAscent());
            g2.dispose();
        }
    }
}
