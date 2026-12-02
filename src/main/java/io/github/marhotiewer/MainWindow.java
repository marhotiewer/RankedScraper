package io.github.marhotiewer;

import com.formdev.flatlaf.themes.FlatMacDarkLaf;
import com.formdev.flatlaf.util.UIScale;
import io.github.marhotiewer.RankedSongScraper.Platform;
import io.github.marhotiewer.RankedSongScraper.RankedSong;
import io.github.marhotiewer.SongBatchDownloader.SongResult;
import io.github.marhotiewer.SongBatchDownloader.Status;

import javax.swing.*;
import javax.swing.border.EmptyBorder;
import javax.swing.plaf.DimensionUIResource;
import java.awt.*;
import java.awt.datatransfer.StringSelection;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;
import java.util.prefs.Preferences;
import java.util.stream.Collectors;

/**
 * The graphical front end: pick a songs folder, press Download, follow the steps on one
 * progress bar, and see each downloaded song appear in the list.
 *
 * <p>All work runs on one background thread; every UI change goes through {@link #ui(Runnable)}.
 *
 * <p>Layout follows one spacing grid: {@link #GAP} between related controls, {@link #SECTION}
 * between sections, {@link #MARGIN} around the window. Controls on one row share one height.
 */
public final class MainWindow extends JFrame {

    private static final int GAP = 8;
    private static final int SECTION = 16;
    private static final int MARGIN = 20;

    private static final int STEPS = 4; // ScoreSaber, BeatLeader, scan folder, download
    private static final String PREF_SONGS_DIR = "songsDir";
    private static final String START_TEXT = "Download";
    private static final String CANCEL_TEXT = "Cancel";

    private static final Color SCORESABER_COLOR = new Color(0xF2C14E);
    private static final Color BEATLEADER_COLOR = new Color(0xC08CFF);

    /** One entry of the downloaded list. */
    private record DownloadedSong(RankedSong song, Path folder) { }

    private final Preferences prefs = Preferences.userNodeForPackage(MainWindow.class);

    private final JTextField folderField = new JTextField();
    private final JButton browseButton = new JButton("Browse…");
    private final JButton startButton = new JButton(START_TEXT);
    private final JLabel stepLabel = new JLabel();
    private final JLabel counterLabel = new JLabel();
    private final JProgressBar progressBar = new JProgressBar();
    private final JLabel countLabel = new JLabel();
    private final DefaultListModel<DownloadedSong> songsModel = new DefaultListModel<>();
    private final JList<DownloadedSong> songList = new JList<>(songsModel) {
        @Override
        protected void paintComponent(Graphics g) {
            super.paintComponent(g);
            if (getModel().getSize() == 0) paintCentered(this, g, "Downloaded songs will appear here");
        }
    };

    private Thread worker; // non-null while a run is in progress (only touched on the EDT)

    /** Sets up the dark theme and shows the window. Safe to call from any thread. */
    public static void open() {
        System.setProperty("apple.awt.application.appearance", "NSAppearanceNameDarkAqua"); // dark macOS title bar
        SwingUtilities.invokeLater(() -> {
            setupLookAndFeel();
            new MainWindow().setVisible(true);
        });
    }

    private static void setupLookAndFeel() {
        if (!FlatMacDarkLaf.setup()) {
            try {
                UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName());
            } catch (ReflectiveOperationException | UnsupportedLookAndFeelException ignored) {
                // keep the default look and feel
            }
            return;
        }
        // a slim, fully rounded progress bar
        UIManager.put("ProgressBar.horizontalSize", new DimensionUIResource(px(146), px(6)));
        UIManager.put("ProgressBar.arc", px(6));
        UIManager.put("ScrollBar.width", px(10));
        UIManager.put("ScrollBar.thumbArc", 999);
        UIManager.put("ScrollBar.thumbInsets", new Insets(2, 2, 2, 2));
        UIManager.put("TitlePane.unifiedBackground", true);
    }

    private MainWindow() {
        super("Ranked Scraper");
        setDefaultCloseOperation(DISPOSE_ON_CLOSE);

        folderField.setText(prefs.get(PREF_SONGS_DIR, ""));
        folderField.putClientProperty("JTextField.placeholderText", "Path to your CustomLevels or songs folder");
        browseButton.addActionListener(e -> browse());
        startButton.addActionListener(e -> startOrCancel());
        fixWidth(startButton, START_TEXT, CANCEL_TEXT); // no jumping when the text changes

        dim(countLabel);
        dim(counterLabel);
        showIdle("Choose your songs folder and press Download.");

        songList.setCellRenderer(new SongCellRenderer());
        songList.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        songList.addMouseListener(new SongListMouseHandler());

        setContentPane(buildContent());
        getRootPane().setDefaultButton(startButton); // accent color, and Enter in the path field starts
        setMinimumSize(px(new Dimension(600, 440)));
        setSize(px(new Dimension(820, 600)));
        setLocationRelativeTo(null);
    }

    // ---------------------------------------------------------------- layout

    private JPanel buildContent() {
        // folder row: [ path field .............. ][ Browse… ][ Download ]  (one shared height)
        JPanel buttons = new JPanel(new BorderLayout(px(GAP), 0));
        buttons.add(browseButton, BorderLayout.WEST);
        buttons.add(startButton, BorderLayout.CENTER);
        JPanel folderRow = new JPanel(new BorderLayout(px(GAP), 0));
        folderRow.add(folderField, BorderLayout.CENTER);
        folderRow.add(buttons, BorderLayout.EAST);

        // list
        JScrollPane listScroll = new JScrollPane(songList);
        listScroll.putClientProperty("JScrollPane.smoothScrolling", true);

        // footer: [ Step 2 of 4 · Fetching ...          page 3 / 80 ]
        //         [ ================--------------------------------- ]
        JPanel statusRow = new JPanel(new BorderLayout(px(SECTION), 0));
        statusRow.add(stepLabel, BorderLayout.CENTER);
        statusRow.add(counterLabel, BorderLayout.EAST);
        JPanel footer = new JPanel(new BorderLayout(0, px(GAP)));
        footer.setBorder(alignWithControls());
        footer.add(statusRow, BorderLayout.NORTH);
        footer.add(progressBar, BorderLayout.CENTER);

        JPanel top = section(header("Songs folder", null), folderRow);
        JPanel center = section(header("Downloaded songs", countLabel), listScroll);

        JPanel root = new JPanel(new BorderLayout(0, px(SECTION + 4)));
        root.setBorder(scaledBorder(MARGIN, MARGIN, MARGIN, MARGIN));
        root.add(top, BorderLayout.NORTH);
        root.add(center, BorderLayout.CENTER);
        root.add(footer, BorderLayout.SOUTH);
        return root;
    }

    /** A section title with an optional dim label on the right, on one baseline. */
    private static JPanel header(String title, JLabel right) {
        JLabel label = new JLabel(title);
        label.putClientProperty("FlatLaf.styleClass", "h4");
        JPanel header = new JPanel(new BorderLayout());
        header.setBorder(alignWithControls());
        header.add(label, BorderLayout.WEST);
        if (right != null) header.add(right, BorderLayout.EAST);
        return header;
    }

    private static JPanel section(JComponent header, JComponent body) {
        JPanel section = new JPanel(new BorderLayout(0, px(GAP)));
        section.add(header, BorderLayout.NORTH);
        section.add(body, BorderLayout.CENTER);
        return section;
    }

    // ---------------------------------------------------------------- actions

    private void browse() {
        JFileChooser chooser = new JFileChooser();
        chooser.setDialogTitle("Choose your songs folder");
        chooser.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);
        Path current = parseFolder(folderField.getText());
        if (current != null && Files.isDirectory(current)) chooser.setCurrentDirectory(current.toFile());
        if (chooser.showOpenDialog(this) == JFileChooser.APPROVE_OPTION) {
            folderField.setText(chooser.getSelectedFile().getAbsolutePath());
        }
    }

    private void startOrCancel() {
        if (worker != null) {
            worker.interrupt();
            startButton.setEnabled(false); // re-enabled when the worker has stopped
            stepLabel.setText("Cancelling…");
            return;
        }

        Path folder = parseFolder(folderField.getText());
        if (folder == null || !Files.isDirectory(folder)) {
            showError("Not an existing folder:\n" + folderField.getText().trim());
            return;
        }
        prefs.put(PREF_SONGS_DIR, folder.toString());
        folderField.setText(folder.toString());

        songsModel.clear();
        updateCount();
        setRunning(true);
        worker = new Thread(() -> run(folder), "ranked-scraper");
        worker.setDaemon(true);
        worker.start();
    }

    private void setRunning(boolean running) {
        folderField.setEnabled(!running);
        browseButton.setEnabled(!running);
        startButton.setEnabled(true);
        startButton.setText(running ? CANCEL_TEXT : START_TEXT);
        getRootPane().setDefaultButton(running ? null : startButton); // Cancel is not the accented action
    }

    // ---------------------------------------------------------------- background work (worker thread)

    private void run(Path folder) {
        try {
            List<RankedSong> songs = scrape();

            step(3, "Checking which songs you already have");
            SongLibrary library = SongLibrary.scan(folder,
                    (f, done, total) -> progress(done, total, done + " / " + total));
            List<RankedSong> missing = songs.stream().filter(s -> !library.contains(s.hash())).toList();

            if (missing.isEmpty()) {
                finish("Everything is up to date. All " + songs.size() + " ranked songs are present.", null);
                return;
            }

            step(4, "Downloading " + missing.size() + " missing songs");
            SongBatchDownloader.Summary summary = download(missing, folder);

            String result = String.format("Done. %d downloaded, %d not found on BeatSaver, %d failed.",
                    summary.count(Status.DOWNLOADED), summary.count(Status.NOT_FOUND), summary.count(Status.FAILED));
            finish(result, summary.problems().isEmpty() ? null : describeProblems(summary, missing));
        } catch (InterruptedException e) {
            finish("Cancelled.", null);
        } catch (IOException | RuntimeException e) {
            finish("Something went wrong.", null);
            ui(() -> showError(e.getMessage() != null ? e.getMessage() : e.toString()));
        } finally {
            ui(() -> {
                worker = null;
                setRunning(false);
            });
        }
    }

    private List<RankedSong> scrape() throws IOException, InterruptedException {
        return new RankedSongScraper().scrape(new RankedSongScraper.ProgressListener() {
            @Override
            public void onPlatformStart(Platform platform) {
                step(platform.ordinal() + 1, "Fetching the " + platform.getDisplayName() + " ranked list");
            }

            @Override
            public void onPageCompleted(Platform platform, int done, int total) {
                progress(done, total, "page " + done + " / " + total);
            }
        });
    }

    private SongBatchDownloader.Summary download(List<RankedSong> missing, Path folder) throws InterruptedException {
        Map<String, RankedSong> byHash = byHash(missing);
        List<String> hashes = missing.stream().map(RankedSong::hash).toList();

        return new SongBatchDownloader().downloadAll(hashes, folder, new SongBatchDownloader.ProgressListener() {
            @Override
            public void onSongStarted(String hash, int index, int total) {
                String name = byHash.get(hash).name();
                ui(() -> stepLabel.setText("Step 4 of " + STEPS + "  ·  Downloading " + name));
                progress(index - 1, total, index + " / " + total);
            }

            @Override
            public void onSongFinished(SongResult result, int completed, int total) {
                progress(completed, total, completed + " / " + total);
                if (result.status() == Status.DOWNLOADED) {
                    DownloadedSong item = new DownloadedSong(byHash.get(result.hash()), result.folder());
                    ui(() -> {
                        songsModel.addElement(item);
                        updateCount();
                    });
                }
            }
        });
    }

    private static String describeProblems(SongBatchDownloader.Summary summary, List<RankedSong> missing) {
        Map<String, RankedSong> byHash = byHash(missing);
        StringBuilder sb = new StringBuilder();
        for (SongResult problem : summary.problems()) {
            sb.append(problem.status() == Status.NOT_FOUND ? "Not found" : "Failed").append(": ")
              .append(byHash.get(problem.hash()).name()).append(" (").append(problem.hash()).append(")\n")
              .append("    ").append(problem.error()).append("\n");
        }
        return sb.toString();
    }

    private static Map<String, RankedSong> byHash(List<RankedSong> songs) {
        return songs.stream().collect(Collectors.toMap(RankedSong::hash, Function.identity(), (a, b) -> a));
    }

    // ---------------------------------------------------------------- progress (any thread)

    /** Starts a new step: the bar resets and shows "working" until the first progress arrives. */
    private void step(int number, String description) {
        ui(() -> {
            stepLabel.setText("Step " + number + " of " + STEPS + "  ·  " + description);
            counterLabel.setText("");
            progressBar.setIndeterminate(true);
        });
    }

    private void progress(int done, int total, String counter) {
        ui(() -> {
            progressBar.setIndeterminate(false);
            progressBar.setMaximum(Math.max(1, total));
            progressBar.setValue(Math.min(done, Math.max(1, total)));
            counterLabel.setText(counter);
        });
    }

    private void finish(String message, String problems) {
        ui(() -> {
            showIdle(message);
            progressBar.setValue(progressBar.getMaximum());
            if (problems != null) showProblems(problems);
        });
    }

    private void showIdle(String message) {
        stepLabel.setText(message);
        counterLabel.setText("");
        progressBar.setIndeterminate(false);
        progressBar.setValue(0);
    }

    private static void ui(Runnable action) {
        SwingUtilities.invokeLater(action);
    }

    // ---------------------------------------------------------------- dialogs (EDT)

    private void updateCount() {
        int n = songsModel.size();
        countLabel.setText(n == 0 ? "" : n + (n == 1 ? " song" : " songs"));
    }

    private void showError(String message) {
        JOptionPane.showMessageDialog(this, message, "Ranked Scraper", JOptionPane.ERROR_MESSAGE);
    }

    private void showProblems(String problems) {
        JTextArea text = new JTextArea(problems, 12, 60);
        text.setEditable(false);
        text.setCaretPosition(0);
        text.setBorder(scaledBorder(GAP, GAP, GAP, GAP));
        JOptionPane.showMessageDialog(this, new JScrollPane(text),
                "Some songs could not be downloaded", JOptionPane.WARNING_MESSAGE);
    }

    private void showInfo(DownloadedSong item) {
        RankedSong song = item.song();
        String rankedOn = song.rankedOn().stream().map(Platform::getDisplayName).collect(Collectors.joining(", "));
        String[][] rows = {
                {"Song", song.name()},
                {"Artist", song.artist()},
                {"Mapper", song.mapper()},
                {"Ranked on", rankedOn},
                {"Hash", song.hash()},
                {"Folder", item.folder().toString()},
        };

        JPanel panel = new JPanel(new GridBagLayout());
        GridBagConstraints c = new GridBagConstraints();
        c.anchor = GridBagConstraints.BASELINE_LEADING;
        int rowGap = px(GAP);
        for (int i = 0; i < rows.length; i++) {
            c.gridy = i;
            c.insets = new Insets(i == 0 ? 0 : rowGap, 0, 0, px(SECTION));

            JLabel name = new JLabel(rows[i][0]);
            dim(name);
            c.gridx = 0;
            c.weightx = 0;
            c.fill = GridBagConstraints.NONE;
            panel.add(name, c);

            JTextField value = new JTextField(rows[i][1], 38); // selectable, so values can be copied
            value.setEditable(false);
            value.setOpaque(false);
            value.setBorder(BorderFactory.createEmptyBorder());
            value.setCaretPosition(0);
            c.gridx = 1;
            c.weightx = 1;
            c.fill = GridBagConstraints.HORIZONTAL;
            c.insets = new Insets(c.insets.top, 0, 0, 0);
            panel.add(value, c);
        }
        JOptionPane.showMessageDialog(this, panel, song.name(), JOptionPane.PLAIN_MESSAGE);
    }

    private void openFolder(Path folder) {
        new Thread(() -> { // Desktop.open can block for a while on some systems
            try {
                FolderOpener.open(folder);
            } catch (IOException e) {
                ui(() -> showError("Could not open " + folder + "\n" + e.getMessage()));
            }
        }, "open-folder").start();
    }

    // ---------------------------------------------------------------- small helpers

    private static Path parseFolder(String text) {
        if (text == null || text.isBlank()) return null;
        try {
            return Path.of(text.trim()).toAbsolutePath().normalize();
        } catch (InvalidPathException e) {
            return null;
        }
    }

    /** Scales a pixel size for the user's font/DPI setting. */
    private static int px(int value) {
        return UIScale.scale(value);
    }

    private static Dimension px(Dimension size) {
        return UIScale.scale(size);
    }

    private static void dim(JComponent c) {
        c.setForeground(UIManager.getColor("Label.disabledForeground"));
    }

    private static EmptyBorder scaledBorder(int top, int left, int bottom, int right) {
        return new EmptyBorder(px(top), px(left), px(bottom), px(right));
    }

    /**
     * Text fields, buttons and the list reserve room around themselves for the focus ring, so
     * their visible edges sit slightly inward. Plain labels and the progress bar get the same
     * inset, so every visible left and right edge lines up exactly.
     */
    private static EmptyBorder alignWithControls() {
        int inset = px(Math.max(0, UIManager.getInt("Component.focusWidth")));
        return new EmptyBorder(0, inset, 0, inset);
    }

    /** Makes the button wide enough for every given text, so it keeps one width. */
    private static void fixWidth(JButton button, String... texts) {
        String original = button.getText();
        int width = 0;
        for (String text : texts) {
            button.setText(text);
            width = Math.max(width, button.getPreferredSize().width);
        }
        button.setText(original);
        button.setPreferredSize(new Dimension(width + px(2 * SECTION), button.getPreferredSize().height));
    }

    /** Draws text exactly centered (horizontally and vertically) in the component. */
    private static void paintCentered(JComponent c, Graphics g, String text) {
        Graphics2D g2 = (Graphics2D) g.create();
        g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g2.setFont(c.getFont());
        g2.setColor(UIManager.getColor("Label.disabledForeground"));
        FontMetrics fm = g2.getFontMetrics();
        int x = (c.getWidth() - fm.stringWidth(text)) / 2;
        int y = (c.getHeight() - fm.getHeight()) / 2 + fm.getAscent();
        g2.drawString(text, x, y);
        g2.dispose();
    }

    private static boolean isMac() {
        return System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("mac");
    }

    // ---------------------------------------------------------------- list rendering

    /**
     * Two-line list entry (song name, then artist and mapper) with ScoreSaber/BeatLeader badges
     * in two fixed columns on the right, so badges line up across rows. Selection is drawn as a
     * rounded, inset highlight.
     */
    private static final class SongCellRenderer extends JPanel implements ListCellRenderer<DownloadedSong> {
        private final JLabel title = new JLabel();
        private final JLabel subtitle = new JLabel();
        private final Badge scoreSaber = new Badge("SS", SCORESABER_COLOR);
        private final Badge beatLeader = new Badge("BL", BEATLEADER_COLOR);
        private boolean selected;
        private Color selectionColor;

        SongCellRenderer() {
            super(new BorderLayout(px(SECTION), 0));
            setOpaque(false);
            setBorder(scaledBorder(GAP + 2, SECTION, GAP + 2, SECTION));

            title.setFont(title.getFont().deriveFont(Font.BOLD));
            JPanel text = new JPanel(new GridLayout(2, 1, 0, px(2)));
            text.setOpaque(false);
            text.add(title);
            text.add(subtitle);

            JPanel badges = new JPanel(new GridLayout(1, 2, px(6), 0));
            badges.setOpaque(false);
            badges.add(scoreSaber);
            badges.add(beatLeader);
            JPanel badgeColumn = new JPanel(new GridBagLayout()); // centers the badges vertically
            badgeColumn.setOpaque(false);
            badgeColumn.add(badges);

            add(text, BorderLayout.CENTER);
            add(badgeColumn, BorderLayout.EAST);
        }

        @Override
        public Component getListCellRendererComponent(JList<? extends DownloadedSong> list, DownloadedSong item,
                                                      int index, boolean isSelected, boolean focused) {
            RankedSong song = item.song();
            title.setText(song.name().isEmpty() ? song.hash() : song.name());
            subtitle.setText(song.artist() + (song.mapper().isEmpty() ? "" : "  ·  " + song.mapper()));
            scoreSaber.setActive(song.isRankedOn(Platform.SCORESABER));
            beatLeader.setActive(song.isRankedOn(Platform.BEATLEADER));

            selected = isSelected;
            selectionColor = list.getSelectionBackground();
            title.setForeground(isSelected ? list.getSelectionForeground() : list.getForeground());
            subtitle.setForeground(isSelected
                    ? list.getSelectionForeground()
                    : UIManager.getColor("Label.disabledForeground"));
            return this;
        }

        @Override
        protected void paintComponent(Graphics g) {
            if (selected) {
                Graphics2D g2 = (Graphics2D) g.create();
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                g2.setColor(selectionColor);
                int inset = px(4);
                int arc = px(10);
                g2.fillRoundRect(inset, inset / 2, getWidth() - 2 * inset, getHeight() - inset, arc, arc);
                g2.dispose();
            }
            super.paintComponent(g);
        }
    }

    /** A small fixed-size pill with a tinted background. Inactive badges keep their space. */
    private static final class Badge extends JComponent {
        private final String text;
        private final Color color;
        private boolean active;

        Badge(String text, Color color) {
            this.text = text;
            this.color = color;
            Font base = UIManager.getFont("Label.font");
            setFont(base.deriveFont(Font.BOLD, base.getSize2D() - 2f));
            Dimension size = new Dimension(px(28), px(18));
            setPreferredSize(size);
            setMinimumSize(size);
        }

        void setActive(boolean active) {
            this.active = active;
        }

        @Override
        protected void paintComponent(Graphics g) {
            if (!active) return;
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            int w = getWidth();
            int h = getHeight();
            g2.setColor(new Color(color.getRed(), color.getGreen(), color.getBlue(), 46));
            g2.fillRoundRect(0, 0, w, h, h, h);
            g2.setColor(color);
            g2.setFont(getFont());
            FontMetrics fm = g2.getFontMetrics();
            g2.drawString(text, (w - fm.stringWidth(text)) / 2, (h - fm.getHeight()) / 2 + fm.getAscent());
            g2.dispose();
        }
    }

    // ---------------------------------------------------------------- context menu

    /** Right click: context menu; double click: song info. */
    private final class SongListMouseHandler extends MouseAdapter {
        @Override
        public void mousePressed(MouseEvent e) { maybeShowMenu(e); }

        @Override
        public void mouseReleased(MouseEvent e) { maybeShowMenu(e); } // popup trigger differs per OS

        @Override
        public void mouseClicked(MouseEvent e) {
            if (SwingUtilities.isLeftMouseButton(e) && e.getClickCount() == 2) {
                DownloadedSong item = itemAt(e);
                if (item != null) showInfo(item);
            }
        }

        private void maybeShowMenu(MouseEvent e) {
            if (!e.isPopupTrigger()) return;
            DownloadedSong item = itemAt(e);
            if (item == null) return;
            songList.setSelectedValue(item, false);

            JPopupMenu menu = new JPopupMenu();
            menu.add(menuItem(isMac() ? "Show in Finder" : "Open folder", () -> openFolder(item.folder())));
            menu.add(menuItem("Song info", () -> showInfo(item)));
            menu.addSeparator();
            menu.add(menuItem("Copy hash", () -> Toolkit.getDefaultToolkit().getSystemClipboard()
                    .setContents(new StringSelection(item.song().hash()), null)));
            menu.show(songList, e.getX(), e.getY());
        }

        /** The item under the mouse, or null if the click was below the last item. */
        private DownloadedSong itemAt(MouseEvent e) {
            int index = songList.locationToIndex(e.getPoint());
            if (index < 0 || !songList.getCellBounds(index, index).contains(e.getPoint())) return null;
            return songsModel.get(index);
        }

        private JMenuItem menuItem(String text, Runnable action) {
            JMenuItem item = new JMenuItem(text);
            item.addActionListener(ev -> action.run());
            return item;
        }
    }
}
