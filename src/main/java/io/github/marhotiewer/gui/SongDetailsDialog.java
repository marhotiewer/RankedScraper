package io.github.marhotiewer.gui;

import io.github.marhotiewer.Platform;
import io.github.marhotiewer.PlayerScore;
import io.github.marhotiewer.RankedDifficulty;
import io.github.marhotiewer.RankedSong;

import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JDialog;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTextField;
import javax.swing.KeyStroke;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.awt.event.KeyEvent;
import java.awt.image.BufferedImage;
import java.nio.file.Path;

import static io.github.marhotiewer.gui.Theme.GAP;
import static io.github.marhotiewer.gui.Theme.MARGIN;
import static io.github.marhotiewer.gui.Theme.SECTION;
import static io.github.marhotiewer.gui.Theme.px;

/**
 * Everything about one ranked map: cover, facts, every ranked difficulty with its stars and
 * leaderboard link, and actions (download or open folder, copy, open on the web).
 */
@SuppressWarnings("serial") // Swing components are never serialized here
final class SongDetailsDialog extends JDialog {

    private static final int COVER = 188;
    private static final String NONE = "–";

    private final Ctx ctx;
    private final RankedSong song;
    private final CoverView cover = new CoverView();

    SongDetailsDialog(Ctx ctx, RankedSong song) {
        super(ctx.frame(), song.displayName(), ModalityType.APPLICATION_MODAL);
        this.ctx = ctx;
        this.song = song;
        setDefaultCloseOperation(DISPOSE_ON_CLOSE);

        JPanel content = new JPanel(new BorderLayout(0, px(SECTION + 4)));
        content.setBorder(Theme.pad(MARGIN));
        content.add(header(), BorderLayout.NORTH);
        content.add(difficulties(), BorderLayout.CENTER);
        content.add(buttons(), BorderLayout.SOUTH);
        setContentPane(content);

        getRootPane().registerKeyboardAction(e -> dispose(),
                KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0), JComponent.WHEN_IN_FOCUSED_WINDOW);

        cover.image = ctx.covers().thumbnail(song);
        ctx.covers().full(song, img -> {
            if (img != null) {
                cover.image = CoverCache.scale(img, px(COVER) * 2);
                cover.repaint();
            }
        });

        pack();
        setMinimumSize(new Dimension(px(640), getHeight()));
        setSize(Math.max(getWidth(), px(ctx.state().hasAccounts() ? 860 : 720)), getHeight());
        setLocationRelativeTo(ctx.frame());
    }

    // ---------------------------------------------------------------- sections

    private JComponent header() {
        JLabel title = new JLabel(song.displayName());
        title.setFont(Theme.font(Font.BOLD, 10));
        JLabel sub = Widgets.dim(song.subName());
        JLabel artist = new JLabel(song.artist().isEmpty() ? NONE : song.artist());
        artist.setFont(Theme.font(Font.PLAIN, 2));

        JPanel tags = Widgets.transparent(null);
        tags.setLayout(new javax.swing.BoxLayout(tags, javax.swing.BoxLayout.X_AXIS));
        for (Platform p : song.rankedOn()) {
            tags.add(new Widgets.Pill(p.displayName(), Theme.platform(p), 0));
            tags.add(javax.swing.Box.createHorizontalStrut(px(6)));
        }
        AppState.Status status = ctx.state().status(song);
        tags.add(new Widgets.Pill(status.label, Theme.status(status), 0));

        JPanel facts = Widgets.transparent(new GridBagLayout());
        Path folder = ctx.state().folderOf(song);
        String[][] rows = {
                {"Mapper", song.mapper().isEmpty() ? NONE : song.mapper()},
                {"BPM", Format.bpm(song.bpm())},
                {"Length", Format.length(song.duration())},
                {"Ranked", Format.date(song.rankedAt())},
                {"Key", song.key().isEmpty() ? NONE : song.key()},
                {"Hash", song.hash()},
                {"Folder", folder == null ? "Not installed" : folder.getFileName() == null ? folder.toString() : folder.getFileName().toString()},
        };
        GridBagConstraints c = new GridBagConstraints();
        c.anchor = GridBagConstraints.WEST;
        for (int i = 0; i < rows.length; i++) {
            c.gridy = i;
            c.gridx = 0;
            c.weightx = 0;
            c.fill = GridBagConstraints.NONE;
            c.insets = new Insets(px(2), 0, px(2), px(SECTION));
            facts.add(Widgets.dim(rows[i][0]), c);
            c.gridx = 1;
            c.weightx = 1;
            c.fill = GridBagConstraints.HORIZONTAL;
            c.insets = new Insets(px(2), 0, px(2), 0);
            JTextField value = selectable(rows[i][1]);
            if ("Folder".equals(rows[i][0]) && folder != null) value.setToolTipText(folder.toString());
            facts.add(value, c);
        }

        JPanel text = Widgets.column(4, title);
        if (!song.subName().isEmpty()) text.add(sub);
        for (JComponent comp : new JComponent[]{artist, tags}) {
            text.add(javax.swing.Box.createVerticalStrut(px(GAP)));
            comp.setAlignmentX(LEFT_ALIGNMENT);
            text.add(comp);
        }
        text.add(javax.swing.Box.createVerticalStrut(px(SECTION)));
        facts.setAlignmentX(LEFT_ALIGNMENT);
        text.add(facts);

        JPanel header = Widgets.transparent(new BorderLayout(px(MARGIN), 0));
        JPanel coverColumn = Widgets.transparent(new BorderLayout());
        coverColumn.add(cover, BorderLayout.NORTH);
        header.add(coverColumn, BorderLayout.WEST);
        header.add(text, BorderLayout.CENTER);
        return header;
    }

    /** One row per ranked difficulty and platform: chip, mode, platform, stars, leaderboard link. */
    private JComponent difficulties() {
        JPanel grid = Widgets.transparent(new GridBagLayout());
        GridBagConstraints c = new GridBagConstraints();
        c.anchor = GridBagConstraints.WEST;
        c.insets = new Insets(px(3), 0, px(3), px(SECTION));
        int y = 0;
        boolean scores = ctx.state().hasAccounts();
        String[] heads = scores
                ? new String[]{"Difficulty", "Mode", "Platform", "Stars", "Your acc", "pp", "Rank", "Result", ""}
                : new String[]{"Difficulty", "Mode", "Platform", "Stars", ""};
        for (int i = 0; i < heads.length; i++) {
            c.gridx = i;
            c.gridy = y;
            c.weightx = i == heads.length - 1 ? 1 : 0;
            JLabel h = Widgets.small(heads[i]);
            grid.add(h, c);
        }
        for (RankedDifficulty d : song.difficulties()) {
            y++;
            c.gridy = y;
            c.gridx = 0;
            c.weightx = 0;
            grid.add(new Widgets.Pill(d.displayName(), Theme.difficulty(d.difficulty()), 76), c);
            c.gridx = 1;
            grid.add(new JLabel(d.characteristic()), c);
            c.gridx = 2;
            JLabel platform = new JLabel(d.platform().displayName());
            platform.setForeground(Theme.isDark() ? Theme.platform(d.platform()) : Theme.mix(Theme.platform(d.platform()), Color.BLACK, 0.3));
            grid.add(platform, c);
            c.gridx = 3;
            JLabel stars = new JLabel(Format.stars(d.stars()) + (d.stars() > 0 ? " ★" : ""));
            stars.setFont(Theme.font(Font.BOLD, 0));
            grid.add(stars, c);
            int col = 4;
            if (scores) {
                PlayerScore score = ctx.state().scores().score(song, d);
                boolean linked = ctx.state().scores().linked().contains(d.platform());
                String none = linked ? "Not played" : "–";
                JLabel acc = new JLabel(score == null ? none : score.hasAccuracy() ? Format.accuracy(score.accuracy()) : "Played");
                acc.setFont(Theme.font(score == null ? Font.PLAIN : Font.BOLD, 0));
                if (score == null) acc.setForeground(Theme.dim());
                c.gridx = col++;
                grid.add(acc, c);
                c.gridx = col++;
                grid.add(score == null ? Widgets.dim("–") : new JLabel(score.pp() > 0 ? Format.count(Math.round(score.pp())) : "–"), c);
                c.gridx = col++;
                grid.add(score == null ? Widgets.dim("–") : new JLabel("#" + Format.count(score.rank())), c);
                c.gridx = col++;
                JComponent result;
                if (score == null) {
                    result = Widgets.dim("–");
                } else if (score.fullCombo()) {
                    result = new Widgets.Pill("Full combo", Theme.SUCCESS, 0);
                } else {
                    int misses = score.missedNotes() + score.badCuts();
                    // no missed notes or bad cuts, yet no full combo: a bomb or a wall broke the combo
                    result = new Widgets.Pill(misses == 0 ? "Not full combo" : Format.plural(misses, "miss", "misses"), Theme.WARNING, 0);
                }
                if (score != null) {
                    result.setToolTipText("<html>Set " + Format.date(score.timeSet())
                            + (score.modifiers().isEmpty() ? "" : "<br>Modifiers: " + score.modifiers())
                            + "<br>" + score.missedNotes() + " missed, " + score.badCuts() + " bad cuts</html>");
                }
                grid.add(result, c);
            }
            c.gridx = col;
            c.weightx = 1;
            if (!d.leaderboardId().isEmpty()) {
                JButton lb = Widgets.flat("Leaderboard", Icons.of(Icons.Kind.LINK, 14),
                        () -> SongActions.browse(ctx, SongActions.leaderboardUrl(d)));
                grid.add(lb, c);
            }
        }
        JPanel wrap = Widgets.transparent(new BorderLayout());
        wrap.add(grid, BorderLayout.NORTH);
        JScrollPane scroll = new JScrollPane(wrap);
        scroll.setBorder(BorderFactory.createEmptyBorder());
        scroll.setOpaque(false);
        scroll.getViewport().setOpaque(false);
        int rows = song.difficulties().size() + 1;
        scroll.setPreferredSize(new Dimension(px(500), Math.min(px(36) * rows + px(8), px(380))));

        Widgets.Card card = Widgets.card("Ranked difficulties", Widgets.dim(Format.plural(song.difficulties().size(), "leaderboard", "leaderboards")), scroll);
        return card;
    }

    private JComponent buttons() {
        JPanel left = Widgets.row(GAP);
        if (!song.key().isEmpty()) {
            left.add(Widgets.button("Copy !bsr", Icons.of(Icons.Kind.COPY, 16), () -> SongActions.copy(ctx, song.bsrCommand(), "Request command")));
            left.add(javax.swing.Box.createHorizontalStrut(px(GAP)));
        }
        left.add(Widgets.button("Copy hash", Icons.of(Icons.Kind.COPY, 16), () -> SongActions.copy(ctx, song.hash(), "Hash")));
        for (SongActions.Link link : SongActions.links(song)) {
            left.add(javax.swing.Box.createHorizontalStrut(px(GAP)));
            left.add(Widgets.flat(link.site(), Icons.of(Icons.Kind.LINK, 14), () -> SongActions.browse(ctx, link.url())));
        }

        Path folder = ctx.state().folderOf(song);
        JButton main;
        if (folder != null) {
            main = Widgets.button(SongActions.isMac() ? "Show in Finder" : "Open folder", Icons.of(Icons.Kind.FOLDER, 16),
                    () -> SongActions.openFolder(ctx, folder));
        } else {
            main = Widgets.primary("Download", Icons.of(Icons.Kind.DOWNLOAD, 16, Color.WHITE), () -> {
                ctx.controller().download(java.util.List.of(song));
                dispose();
            });
            main.setEnabled(!ctx.state().busy() && ctx.state().songsDir() != null);
            if (!main.isEnabled()) main.setToolTipText(ctx.state().busy() ? "Wait for the running job to finish" : "Choose your songs folder first");
        }
        JButton close = Widgets.button("Close", null, this::dispose);
        getRootPane().setDefaultButton(close);
        // focus the button, not the first selectable value (which would show a text cursor)
        addWindowListener(new java.awt.event.WindowAdapter() {
            @Override
            public void windowOpened(java.awt.event.WindowEvent e) {
                close.requestFocusInWindow();
            }
        });

        JPanel bar = Widgets.transparent(new BorderLayout(px(SECTION), 0));
        bar.add(left, BorderLayout.WEST);
        bar.add(Widgets.row(GAP, main, close), BorderLayout.EAST);
        return bar;
    }

    /** Read-only but selectable, so values can be copied; looks like a plain label. */
    private static JTextField selectable(String text) {
        JTextField field = new JTextField(text, 30);
        field.setEditable(false);
        field.setOpaque(false);
        field.setBorder(BorderFactory.createEmptyBorder());
        field.setCaretPosition(0);
        return field;
    }

    /** The cover as a large rounded tile; a placeholder until it has loaded. */
    private final class CoverView extends JComponent {
        BufferedImage image;

        CoverView() {
            Dimension d = new Dimension(px(COVER), px(COVER));
            setPreferredSize(d);
            setMinimumSize(d);
        }

        @Override
        protected void paintComponent(Graphics g) {
            int size = Math.min(getWidth(), getHeight());
            Widgets.paintCover((Graphics2D) g, image, song.hash(), 0, 0, size, px(18));
        }
    }
}
