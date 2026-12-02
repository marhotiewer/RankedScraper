package io.github.marhotiewer;

import com.formdev.flatlaf.FlatLightLaf;
import com.formdev.flatlaf.util.UIScale;
import io.github.marhotiewer.RankedSongScraper.Platform;
import io.github.marhotiewer.RankedSongScraper.RankedSong;
import io.github.marhotiewer.SongBatchDownloader.SongResult;
import io.github.marhotiewer.SongBatchDownloader.Status;

import javax.swing.*;
import javax.swing.border.EmptyBorder;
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
 * The graphical front end: pick a songs folder, press Download, watch one progress bar walk
 * through the steps, and see each downloaded song appear in the list.
 *
 * <p>All work runs on one background thread; every UI change goes through {@link #ui(Runnable)}.
 */
public final class MainWindow extends JFrame {

    private static final int STEPS = 4; // ScoreSaber, BeatLeader, scan folder, download
    private static final String PREF_SONGS_DIR = "songsDir";

    /** One entry of the downloaded list. */
    private record DownloadedSong(RankedSong song, Path folder) { }

    private final Preferences prefs = Preferences.userNodeForPackage(MainWindow.class);

    private final JTextField folderField = new JTextField();
    private final JButton browseButton = new JButton("Browse…");
    private final JButton startButton = new JButton("Download missing songs");
    private final JLabel stepLabel = new JLabel("Choose your songs folder and press Download.");
    private final JProgressBar progressBar = new JProgressBar();
    private final DefaultListModel<DownloadedSong> songsModel = new DefaultListModel<>();
    private final JList<DownloadedSong> songList = new JList<>(songsModel) {
        @Override
        protected void paintComponent(Graphics g) {
            super.paintComponent(g);
            if (getModel().getSize() == 0) paintPlaceholder(this, g, "Downloaded songs will appear here");
        }
    };
    private final JLabel countLabel = new JLabel(" ");

    private Thread worker; // non-null while a run is in progress (only touched on the EDT)

    /** Sets up the look and feel and shows the window. Safe to call from any thread. */
    public static void open() {
        SwingUtilities.invokeLater(() -> {
            if (!FlatLightLaf.setup()) {
                try {
                    UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName());
                } catch (ReflectiveOperationException | UnsupportedLookAndFeelException ignored) {
                    // keep the default look and feel
                }
            }
            new MainWindow().setVisible(true);
        });
    }

    private MainWindow() {
        super("Ranked Scraper");
        setDefaultCloseOperation(DISPOSE_ON_CLOSE);
        setContentPane(buildContent());
        setMinimumSize(new Dimension(560, 420));
        setSize(760, 560);
        setLocationRelativeTo(null);

        folderField.setText(prefs.get(PREF_SONGS_DIR, ""));
        folderField.putClientProperty("JTextField.placeholderText", "Path to your CustomLevels / songs folder");
        folderField.addActionListener(e -> startOrCancel());
        browseButton.addActionListener(e -> browse());
        startButton.addActionListener(e -> startOrCancel());
        getRootPane().setDefaultButton(startButton);

        progressBar.setStringPainted(true);
        progressBar.setString("");
        progressBar.putClientProperty("JProgressBar.largeHeight", true); // fill the height below
        progressBar.setPreferredSize(new Dimension(0, UIScale.scale(22)));

        songList.setCellRenderer(new SongCellRenderer());
        songList.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        songList.addMouseListener(new SongListMouseHandler());
    }

    // ---------------------------------------------------------------- layout

    private JPanel buildContent() {
        JPanel root = new JPanel(new BorderLayout(0, 12));
        root.setBorder(new EmptyBorder(16, 16, 16, 16));

        // top: folder selection
        JLabel folderLabel = new JLabel("Songs folder");
        folderLabel.putClientProperty("FlatLaf.styleClass", "h4");
        JPanel folderRow = new JPanel(new BorderLayout(8, 0));
        folderRow.add(folderField, BorderLayout.CENTER);
        folderRow.add(browseButton, BorderLayout.EAST);
        JPanel top = new JPanel(new BorderLayout(0, 6));
        top.add(folderLabel, BorderLayout.NORTH);
        top.add(folderRow, BorderLayout.CENTER);

        // center: downloaded songs
        JLabel listLabel = new JLabel("Downloaded songs");
        listLabel.putClientProperty("FlatLaf.styleClass", "h4");
        countLabel.setForeground(UIManager.getColor("Label.disabledForeground"));
        JPanel listHeader = new JPanel(new BorderLayout());
        listHeader.add(listLabel, BorderLayout.WEST);
        listHeader.add(countLabel, BorderLayout.EAST);
        JPanel center = new JPanel(new BorderLayout(0, 6));
        center.add(listHeader, BorderLayout.NORTH);
        center.add(new JScrollPane(songList), BorderLayout.CENTER);

        // bottom: progress + start button
        JPanel progressPanel = new JPanel(new BorderLayout(0, 4));
        progressPanel.add(stepLabel, BorderLayout.NORTH);
        progressPanel.add(progressBar, BorderLayout.CENTER);
        startButton.putClientProperty("JButton.buttonType", "default");
        JPanel bottom = new JPanel(new BorderLayout(12, 0));
        bottom.add(progressPanel, BorderLayout.CENTER);
        bottom.add(startButton, BorderLayout.EAST);

        root.add(top, BorderLayout.NORTH);
        root.add(center, BorderLayout.CENTER);
        root.add(bottom, BorderLayout.SOUTH);
        return root;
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
        startButton.setText(running ? "Cancel" : "Download missing songs");
    }

    // ---------------------------------------------------------------- background work (worker thread)

    private void run(Path folder) {
        try {
            List<RankedSong> songs = scrape();

            step(3, "Checking which songs you already have");
            SongLibrary library = SongLibrary.scan(folder,
                    (f, done, total) -> progress(done, total, done + " / " + total + " folders"));
            List<RankedSong> missing = songs.stream().filter(s -> !library.contains(s.hash())).toList();

            if (missing.isEmpty()) {
                finish("Everything is up to date: all " + songs.size() + " ranked songs are present.", null);
                return;
            }

            step(4, "Downloading " + missing.size() + " missing songs");
            SongBatchDownloader.Summary summary = download(missing, folder);

            String result = String.format("Done: %d downloaded, %d not found on BeatSaver, %d failed.",
                    summary.count(Status.DOWNLOADED), summary.count(Status.NOT_FOUND), summary.count(Status.FAILED));
            finish(result, summary.problems().isEmpty() ? null : describeProblems(summary, missing));
        } catch (InterruptedException e) {
            finish("Cancelled.", null);
        } catch (IOException | RuntimeException e) {
            finish("Failed.", null);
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
                progress(index - 1, total, index + " / " + total + "  " + byHash.get(hash).name());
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
            stepLabel.setText("Step " + number + " of " + STEPS + ": " + description);
            progressBar.setIndeterminate(true);
            progressBar.setString("");
        });
    }

    private void progress(int done, int total, String text) {
        ui(() -> {
            progressBar.setIndeterminate(false);
            progressBar.setMaximum(Math.max(1, total));
            progressBar.setValue(Math.min(done, Math.max(1, total)));
            progressBar.setString(text);
        });
    }

    private void finish(String message, String problems) {
        ui(() -> {
            stepLabel.setText(message);
            progressBar.setIndeterminate(false);
            progressBar.setValue(progressBar.getMaximum());
            progressBar.setString("");
            if (problems != null) showProblems(problems);
        });
    }

    private static void ui(Runnable action) {
        SwingUtilities.invokeLater(action);
    }

    // ---------------------------------------------------------------- dialogs and helpers (EDT)

    private void updateCount() {
        int n = songsModel.size();
        countLabel.setText(n == 0 ? " " : n + (n == 1 ? " song" : " songs"));
    }

    private void showError(String message) {
        JOptionPane.showMessageDialog(this, message, "Ranked Scraper", JOptionPane.ERROR_MESSAGE);
    }

    private void showProblems(String problems) {
        JTextArea text = new JTextArea(problems, 12, 60);
        text.setEditable(false);
        text.setCaretPosition(0);
        JOptionPane.showMessageDialog(this, new JScrollPane(text),
                "Some songs could not be downloaded", JOptionPane.WARNING_MESSAGE);
    }

    private void showInfo(DownloadedSong item) {
        RankedSong song = item.song();
        String rankedOn = song.rankedOn().stream().map(Platform::getDisplayName).collect(Collectors.joining(", "));

        JPanel panel = new JPanel(new GridBagLayout());
        GridBagConstraints label = new GridBagConstraints();
        label.anchor = GridBagConstraints.WEST;
        label.insets = new Insets(3, 0, 3, 12);
        GridBagConstraints value = new GridBagConstraints();
        value.gridwidth = GridBagConstraints.REMAINDER;
        value.fill = GridBagConstraints.HORIZONTAL;
        value.weightx = 1;

        String[][] rows = {
                {"Song", song.name()},
                {"Artist", song.artist()},
                {"Mapper", song.mapper()},
                {"Ranked on", rankedOn},
                {"Hash", song.hash()},
                {"Folder", item.folder().toString()},
        };
        for (String[] row : rows) {
            JLabel name = new JLabel(row[0]);
            name.setForeground(UIManager.getColor("Label.disabledForeground"));
            JTextField field = new JTextField(row[1], 36); // selectable, so values can be copied
            field.setEditable(false);
            field.setBorder(BorderFactory.createEmptyBorder(2, 0, 2, 0));
            field.setBackground(panel.getBackground());
            field.setCaretPosition(0);
            panel.add(name, label);
            panel.add(field, value);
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

    private static Path parseFolder(String text) {
        if (text == null || text.isBlank()) return null;
        try {
            return Path.of(text.trim()).toAbsolutePath().normalize();
        } catch (InvalidPathException e) {
            return null;
        }
    }

    private static void paintPlaceholder(JComponent c, Graphics g, String text) {
        Graphics2D g2 = (Graphics2D) g.create();
        g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g2.setColor(UIManager.getColor("Label.disabledForeground"));
        FontMetrics fm = g2.getFontMetrics();
        g2.drawString(text, (c.getWidth() - fm.stringWidth(text)) / 2, c.getHeight() / 2);
        g2.dispose();
    }

    // ---------------------------------------------------------------- list rendering and context menu

    /** Two-line list entry: song name, then artist and mapper, with ranked-platform tags on the right. */
    private static final class SongCellRenderer extends JPanel implements ListCellRenderer<DownloadedSong> {
        private final JLabel title = new JLabel();
        private final JLabel subtitle = new JLabel();
        private final JLabel tags = new JLabel();

        SongCellRenderer() {
            super(new BorderLayout(12, 0));
            setBorder(new EmptyBorder(6, 10, 6, 10));
            title.setFont(title.getFont().deriveFont(Font.BOLD));
            subtitle.setFont(subtitle.getFont().deriveFont(subtitle.getFont().getSize2D() - 1f));
            JPanel text = new JPanel(new GridLayout(2, 1, 0, 1));
            text.setOpaque(false);
            text.add(title);
            text.add(subtitle);
            add(text, BorderLayout.CENTER);
            add(tags, BorderLayout.EAST);
        }

        @Override
        public Component getListCellRendererComponent(JList<? extends DownloadedSong> list, DownloadedSong item,
                                                      int index, boolean selected, boolean focused) {
            RankedSong song = item.song();
            title.setText(song.name().isEmpty() ? song.hash() : song.name());
            subtitle.setText(song.artist() + (song.mapper().isEmpty() ? "" : "  ·  mapped by " + song.mapper()));
            tags.setText(song.rankedOn().stream()
                    .map(p -> p == Platform.SCORESABER ? "SS" : "BL")
                    .collect(Collectors.joining("  ")));

            Color fg = selected ? list.getSelectionForeground() : list.getForeground();
            Color dim = selected ? fg : UIManager.getColor("Label.disabledForeground");
            setBackground(selected ? list.getSelectionBackground() : list.getBackground());
            title.setForeground(fg);
            subtitle.setForeground(dim);
            tags.setForeground(dim);
            return this;
        }
    }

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
            menu.add(menuItem("Song info…", () -> showInfo(item)));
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

    private static boolean isMac() {
        return System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("mac");
    }
}
