package io.github.marhotiewer;

import io.github.marhotiewer.RankedSongScraper.Platform;
import io.github.marhotiewer.RankedSongScraper.RankedSong;

import javax.imageio.ImageIO;
import javax.swing.*;
import java.awt.*;
import java.awt.datatransfer.StringSelection;
import java.awt.event.KeyEvent;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.awt.geom.RoundRectangle2D;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Path;
import java.util.function.Consumer;

import static io.github.marhotiewer.Ui.*;

/**
 * Details of one downloaded song: cover, title, artist and ranked platforms at the top, then
 * mapper, BPM, difficulties, hash and folder in an aligned grid, with actions at the bottom.
 * Extra details come from the map's Info.dat; if it cannot be read, those rows show "–".
 */
@SuppressWarnings("serial") // Swing components are never serialized here
final class SongInfoDialog extends JDialog {

    private static final int COVER = 112;
    private static final int ROW_HEIGHT = 24;
    private static final String NONE = "–";

    /**
     * @param openFolder called to open the song folder (so the caller decides how and on which thread)
     */
    SongInfoDialog(Window owner, RankedSong song, Path folder, Consumer<Path> openFolder) {
        super(owner, "Song info", ModalityType.APPLICATION_MODAL);
        setDefaultCloseOperation(DISPOSE_ON_CLOSE);

        MapInfo info = readInfo(folder);

        JPanel content = new JPanel(new BorderLayout(0, px(MARGIN)));
        content.setBorder(scaledBorder(MARGIN, MARGIN, MARGIN, MARGIN));
        JComponent header = header(song, info);
        JComponent details = details(song, folder, info);
        header.setBorder(alignWithControls()); // line up with the buttons' visible edges
        details.setBorder(alignWithControls());
        content.add(header, BorderLayout.NORTH);
        content.add(details, BorderLayout.CENTER);
        content.add(buttons(song, folder, openFolder), BorderLayout.SOUTH);
        setContentPane(content);

        // Escape closes, like any dialog
        getRootPane().registerKeyboardAction(e -> dispose(),
                KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0), JComponent.WHEN_IN_FOCUSED_WINDOW);

        pack();
        setMinimumSize(getSize());
        setResizable(false);
        setLocationRelativeTo(owner);
    }

    // ---------------------------------------------------------------- sections

    /** [cover]  Title / sub title / artist / platform tags, vertically centered next to the cover. */
    private static JComponent header(RankedSong song, MapInfo info) {
        JLabel title = new JLabel(song.name().isEmpty() ? song.hash() : song.name());
        title.putClientProperty("FlatLaf.styleClass", "h2");

        String sub = info != null && !info.subTitle().isEmpty() ? info.subTitle() : "";
        JLabel subtitle = dim(new JLabel(sub));
        JLabel artist = new JLabel(song.artist().isEmpty() ? NONE : song.artist());

        JPanel tags = row();
        for (Platform platform : song.rankedOn()) {
            if (tags.getComponentCount() > 0) tags.add(Box.createHorizontalStrut(px(6)));
            tags.add(new Pill(platform.getDisplayName(), platform == Platform.SCORESABER
                    ? SCORESABER_COLOR : BEATLEADER_COLOR, 0));
        }

        JPanel text = new JPanel();
        text.setLayout(new BoxLayout(text, BoxLayout.Y_AXIS));
        text.add(left(title));
        if (!sub.isEmpty()) text.add(left(subtitle));
        text.add(Box.createVerticalStrut(px(2)));
        text.add(left(artist));
        text.add(Box.createVerticalStrut(px(GAP + 2)));
        text.add(left(tags));

        JPanel textColumn = new JPanel(new GridBagLayout()); // centers the text block next to the cover
        GridBagConstraints c = new GridBagConstraints();
        c.anchor = GridBagConstraints.WEST;
        c.weightx = 1;
        c.fill = GridBagConstraints.HORIZONTAL;
        textColumn.add(text, c);

        JPanel header = new JPanel(new BorderLayout(px(MARGIN), 0));
        header.add(new Cover(info != null ? info.coverImage() : null), BorderLayout.WEST);
        header.add(textColumn, BorderLayout.CENTER);
        return header;
    }

    /** A two-column grid; every row has the same height, so the spacing is perfectly even. */
    private static JComponent details(RankedSong song, Path folder, MapInfo info) {
        JPanel difficulties = row();
        if (info != null) {
            for (String difficulty : info.difficulties()) {
                if (difficulties.getComponentCount() > 0) difficulties.add(Box.createHorizontalStrut(px(6)));
                difficulties.add(new Pill(difficulty, difficultyColor(difficulty), 0));
            }
        }
        if (difficulties.getComponentCount() == 0) difficulties.add(new JLabel(NONE));

        String bpm = info == null || info.bpm() <= 0 ? NONE
                : info.bpm() == Math.rint(info.bpm()) ? String.valueOf((long) info.bpm())
                : String.format("%.1f", info.bpm());

        Object[][] rows = {
                {"Mapper", song.mapper().isEmpty() ? NONE : song.mapper()},
                {"BPM", bpm},
                {"Difficulties", difficulties},
                {"Hash", song.hash()},
                {"Folder", folder.getFileName() != null ? folder.getFileName().toString() : folder.toString()},
        };

        JPanel grid = new JPanel(new GridBagLayout());
        GridBagConstraints c = new GridBagConstraints();
        c.gridy = 0;
        for (Object[] row : rows) {
            c.gridx = 0;
            c.weightx = 0;
            c.fill = GridBagConstraints.NONE;
            c.anchor = GridBagConstraints.WEST;
            c.insets = new Insets(0, 0, 0, px(MARGIN));
            grid.add(fixedHeight(dim(new JLabel((String) row[0]))), c);

            c.gridx = 1;
            c.weightx = 1;
            c.fill = GridBagConstraints.HORIZONTAL;
            c.insets = new Insets(0, 0, 0, 0);
            JComponent value = row[1] instanceof JComponent component ? component : selectableText((String) row[1]);
            if ("Folder".equals(row[0])) value.setToolTipText(folder.toString()); // the full path
            grid.add(fixedHeight(value), c);
            c.gridy++;
        }

        // a hairline above the grid separates it from the header
        JPanel section = new JPanel(new BorderLayout(0, px(SECTION)));
        section.add(new JSeparator(), BorderLayout.NORTH);
        section.add(grid, BorderLayout.CENTER);
        return section;
    }

    /** [Copy hash] [Open folder] ............................ [Close] */
    private JComponent buttons(RankedSong song, Path folder, Consumer<Path> openFolder) {
        JButton copy = new JButton("Copy hash");
        copy.addActionListener(e -> Toolkit.getDefaultToolkit().getSystemClipboard()
                .setContents(new StringSelection(song.hash()), null));
        JButton open = new JButton("Open folder");
        open.addActionListener(e -> openFolder.accept(folder));
        JButton close = new JButton("Close");
        close.addActionListener(e -> dispose());
        getRootPane().setDefaultButton(close);
        addWindowListener(new WindowAdapter() {
            @Override
            public void windowOpened(WindowEvent e) {
                close.requestFocusInWindow(); // not a text field, so no caret shows on open
            }
        });

        JPanel left = new JPanel(new GridLayout(1, 0, px(GAP), 0)); // equal widths
        left.add(copy);
        left.add(open);
        JPanel buttons = new JPanel(new BorderLayout());
        buttons.add(left, BorderLayout.WEST);
        buttons.add(close, BorderLayout.EAST);
        int width = Math.max(copy.getPreferredSize().width, open.getPreferredSize().width); // all three equal
        close.setPreferredSize(new Dimension(width, close.getPreferredSize().height));
        return buttons;
    }

    // ---------------------------------------------------------------- helpers

    private static MapInfo readInfo(Path folder) {
        try {
            return MapInfo.read(folder);
        } catch (IOException | RuntimeException e) {
            return null; // folder moved or Info.dat broken: show what we know from the ranked list
        }
    }

    /** Read-only but selectable, so values can be copied; looks like a plain label. */
    private static JTextField selectableText(String text) {
        JTextField field = new JTextField(text, 34);
        field.setEditable(false);
        field.setOpaque(false);
        field.setBorder(BorderFactory.createEmptyBorder());
        field.setCaretPosition(0);
        return field;
    }

    /** Wraps the component in a box of exactly one row height, vertically centered. */
    private static JComponent fixedHeight(JComponent component) {
        JPanel box = new JPanel(new GridBagLayout()) {
            @Override
            public Dimension getPreferredSize() {
                return new Dimension(super.getPreferredSize().width, px(ROW_HEIGHT));
            }
        };
        GridBagConstraints c = new GridBagConstraints();
        c.anchor = GridBagConstraints.WEST;
        c.weightx = 1;
        c.fill = component instanceof JTextField ? GridBagConstraints.HORIZONTAL : GridBagConstraints.NONE;
        box.add(component, c);
        return box;
    }

    /** A horizontal row of components without the edge gaps FlowLayout would add. */
    private static JPanel row() {
        JPanel row = new JPanel();
        row.setLayout(new BoxLayout(row, BoxLayout.X_AXIS));
        return row;
    }

    private static JComponent left(JComponent c) {
        c.setAlignmentX(Component.LEFT_ALIGNMENT);
        return c;
    }

    /** The map's cover, cropped to a square and drawn as a smooth rounded tile; a plain tile if there is none. */
    private static final class Cover extends JComponent {
        private final BufferedImage image;
        private BufferedImage scaled; // cached for the current device pixel size

        Cover(Path file) {
            this.image = load(file);
            Dimension size = new Dimension(px(COVER), px(COVER));
            setPreferredSize(size);
            setMinimumSize(size);
        }

        private static BufferedImage load(Path file) {
            if (file == null) return null;
            try {
                return ImageIO.read(file.toFile()); // null if the format is not supported
            } catch (IOException | RuntimeException e) {
                return null;
            }
        }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            int size = Math.min(getWidth(), getHeight());
            int arc = px(14);
            Shape tile = new RoundRectangle2D.Float(0, 0, size, size, arc, arc);

            if (image == null) {
                g2.setColor(UIManager.getColor("List.background"));
                g2.fill(tile);
                g2.setColor(dimColor());
                g2.setFont(UIManager.getFont("Label.font"));
                drawCentered(g2, "No cover", size, size);
            } else {
                // filling the shape with the image as a texture keeps the rounded corners anti-aliased
                int devicePixels = (int) Math.ceil(size * g2.getTransform().getScaleX());
                g2.setPaint(new TexturePaint(scaledImage(devicePixels), new Rectangle(0, 0, size, size)));
                g2.fill(tile);
            }
            g2.dispose();
        }

        /** The centered square crop of the image, smoothly scaled to the given pixel size. */
        private BufferedImage scaledImage(int pixels) {
            if (scaled != null && scaled.getWidth() == pixels) return scaled;
            int side = Math.min(image.getWidth(), image.getHeight());
            BufferedImage square = image.getSubimage(
                    (image.getWidth() - side) / 2, (image.getHeight() - side) / 2, side, side);
            Image smooth = square.getScaledInstance(pixels, pixels, Image.SCALE_SMOOTH); // area averaging
            scaled = new BufferedImage(pixels, pixels, BufferedImage.TYPE_INT_ARGB);
            Graphics2D g = scaled.createGraphics();
            g.drawImage(smooth, 0, 0, null);
            g.dispose();
            return scaled;
        }
    }
}
