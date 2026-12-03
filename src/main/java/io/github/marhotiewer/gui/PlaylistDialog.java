package io.github.marhotiewer.gui;

import io.github.marhotiewer.PlayerScore;
import io.github.marhotiewer.PlaylistRecipe;
import io.github.marhotiewer.RankedDifficulty;
import io.github.marhotiewer.ScoreBook;
import io.github.marhotiewer.SongFilter;

import javax.swing.BorderFactory;
import javax.swing.DefaultListModel;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JDialog;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JSpinner;
import javax.swing.JTextField;
import javax.swing.KeyStroke;
import javax.swing.ListCellRenderer;
import javax.swing.SpinnerNumberModel;
import javax.swing.Timer;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.awt.event.KeyEvent;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import static io.github.marhotiewer.gui.Theme.GAP;
import static io.github.marhotiewer.gui.Theme.MARGIN;
import static io.github.marhotiewer.gui.Theme.SECTION;
import static io.github.marhotiewer.gui.Theme.px;

/**
 * Makes a playlist from filters, or changes the filters of one: platform, stars, installed or
 * missing, what you did on the map, order and size, with a live preview of the maps it will hold.
 */
@SuppressWarnings("serial") // Swing components are never serialized here
final class PlaylistDialog extends JDialog {

    /** What was chosen: the playlist title, its recipe and whether to download its missing maps now. */
    record Choice(String title, PlaylistRecipe recipe, boolean download) { }

    private static final String NO_LIMIT_HINT = "0 means no limit";

    private final Ctx ctx;
    private final JTextField name = new JTextField(24);
    private boolean nameTyped; // until you type a name, it follows the filters
    private final JComboBox<SongFilter.Scope> scope = new JComboBox<>(SongFilter.Scope.values());
    private final JSpinner minStars = new JSpinner(new SpinnerNumberModel(0.0, 0.0, Settings.NO_MAX_STARS, 0.5));
    private final JSpinner maxStars = new JSpinner(new SpinnerNumberModel(Settings.NO_MAX_STARS, 0.0, Settings.NO_MAX_STARS, 0.5));
    private final Widgets.Segmented installed;
    private final JComboBox<ScoreBook.PlayFilter> play = new JComboBox<>(ScoreBook.PlayFilter.values());
    private final JSpinner accuracy = new JSpinner(new SpinnerNumberModel(100.0, 1.0, 100.0, 0.5));
    private final JComboBox<PlaylistRecipe.Order> order = new JComboBox<>(PlaylistRecipe.Order.values());
    private final JSpinner limit = new JSpinner(new SpinnerNumberModel(0, 0, 10_000, 5));
    private final JCheckBox download = new JCheckBox("Download the missing maps right away");

    private final DefaultListModel<PlaylistRecipe.Pick> preview = new DefaultListModel<>();
    private final JLabel summary = new JLabel(" ");
    private final JButton create;
    private final Timer update = new Timer(120, e -> updatePreview());
    private Choice choice;

    private PlaylistDialog(Ctx ctx, String title, PlaylistRecipe recipe, boolean editing) {
        super(ctx.frame(), editing ? "Change the filters of “" + title + "”" : "New playlist", ModalityType.APPLICATION_MODAL);
        this.ctx = ctx;
        setDefaultCloseOperation(DISPOSE_ON_CLOSE);
        update.setRepeats(false);

        installed = new Widgets.Segmented(java.util.Arrays.stream(PlaylistRecipe.Installed.values())
                .map(Object::toString).toArray(String[]::new), recipe.installed().ordinal(), 0, i -> changed());

        name.setText(title);
        nameTyped = editing;
        name.putClientProperty("JTextField.placeholderText", "Playlist name");
        name.getDocument().addDocumentListener(new DocumentListener() {
            @Override public void insertUpdate(DocumentEvent e) { typed(); }
            @Override public void removeUpdate(DocumentEvent e) { typed(); }
            @Override public void changedUpdate(DocumentEvent e) { typed(); }
        });
        scope.setSelectedItem(recipe.scope());
        minStars.setValue(recipe.minStars());
        maxStars.setValue(recipe.maxStars() == Double.POSITIVE_INFINITY ? Settings.NO_MAX_STARS : Math.min(recipe.maxStars(), Settings.NO_MAX_STARS));
        maxStars.setToolTipText("20 means no upper limit");
        play.setSelectedItem(recipe.play());
        accuracy.setValue(recipe.belowAccuracy() >= 1 ? 100.0 : recipe.belowAccuracy() * 100);
        accuracy.setToolTipText("Only difficulties you played below this accuracy (100 means no limit)");
        order.setSelectedItem(recipe.order());
        limit.setValue(recipe.limit());
        limit.setToolTipText(NO_LIMIT_HINT);
        for (JSpinner sp : new JSpinner[]{minStars, maxStars, accuracy, limit}) {
            ((JSpinner.DefaultEditor) sp.getEditor()).getTextField().setColumns(4);
            sp.addChangeListener(e -> changed());
        }
        for (JComboBox<?> box : List.of(scope, play, order)) box.addActionListener(e -> changed());

        boolean accounts = ctx.state().hasAccounts();
        boolean canDownload = ctx.state().songsDir() != null && !ctx.state().busy();
        download.setEnabled(canDownload);
        download.setSelected(canDownload && !editing);
        if (!canDownload) download.setToolTipText(ctx.state().busy() ? "Wait for the running job to finish" : "Choose your songs folder first");

        create = Widgets.primary(editing ? "Save and update" : "Create playlist", Icons.of(Icons.Kind.PLAYLIST, 16, Color.WHITE), this::finish);
        JButton cancel = Widgets.button("Cancel", null, this::dispose);

        // the form: labels on the left, controls on the right
        JPanel form = Widgets.transparent(new GridBagLayout());
        int row = 0;
        addRow(form, row++, "Name", name, null);
        addRow(form, row++, "Platform", Widgets.row(GAP, scope), null);
        addRow(form, row++, "Stars", Widgets.row(6, minStars, Widgets.dim("to"), maxStars), null);
        addRow(form, row++, "Maps", Widgets.row(GAP, installed), null);
        addRow(form, row++, "Your scores", Widgets.row(GAP, play, Widgets.dim("accuracy below"), accuracy, Widgets.dim("%")),
                accounts ? null : "Link your ScoreSaber or BeatLeader account in Settings to pick maps by your scores.");
        addRow(form, row++, "Order", Widgets.row(GAP, order, Widgets.dim("at most"), limit, Widgets.dim("maps")), null);
        if (!accounts) {
            play.setEnabled(false);
            accuracy.setEnabled(false);
        }

        JList<PlaylistRecipe.Pick> list = new JList<>(preview);
        list.setCellRenderer(new PickRenderer());
        list.setFixedCellHeight(px(48));
        list.setFocusable(false);
        list.setSelectionModel(new javax.swing.DefaultListSelectionModel() {
            @Override
            public void setSelectionInterval(int a, int b) {
                // a preview: nothing to select
            }
        });
        ctx.covers().addListener(list::repaint);
        JScrollPane scroll = new JScrollPane(list);
        scroll.setBorder(BorderFactory.createLineBorder(Theme.border()));
        scroll.setPreferredSize(new Dimension(px(560), px(230)));

        summary.setFont(Theme.font(Font.BOLD, 0));
        JPanel previewHead = Widgets.transparent(new BorderLayout(px(GAP), 0));
        previewHead.add(Widgets.heading("Preview"), BorderLayout.WEST);
        previewHead.add(summary, BorderLayout.EAST);
        JPanel previewPanel = Widgets.transparent(new BorderLayout(0, px(GAP)));
        previewPanel.add(previewHead, BorderLayout.NORTH);
        previewPanel.add(scroll, BorderLayout.CENTER);

        JPanel bottom = Widgets.transparent(new BorderLayout(px(SECTION), 0));
        bottom.add(download, BorderLayout.WEST);
        bottom.add(Widgets.row(GAP, cancel, create), BorderLayout.EAST);

        JPanel content = new JPanel(new BorderLayout(0, px(SECTION + 4)));
        content.setBorder(Theme.pad(MARGIN));
        content.add(form, BorderLayout.NORTH);
        content.add(previewPanel, BorderLayout.CENTER);
        content.add(bottom, BorderLayout.SOUTH);
        setContentPane(content);

        getRootPane().setDefaultButton(create);
        getRootPane().registerKeyboardAction(e -> dispose(),
                KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0), JComponent.WHEN_IN_FOCUSED_WINDOW);
        updatePreview();
        pack();
        setMinimumSize(getSize());
        setLocationRelativeTo(ctx.frame());
    }

    /** Asks for a new playlist; null if cancelled. */
    static Choice create(Ctx ctx) {
        PlaylistDialog d = new PlaylistDialog(ctx, "", defaultRecipe(ctx), false);
        d.setVisible(true);
        return d.choice;
    }

    /** Asks for new filters for an existing playlist; null if cancelled. */
    static Choice edit(Ctx ctx, String title, PlaylistRecipe recipe) {
        PlaylistDialog d = new PlaylistDialog(ctx, title, recipe, true);
        d.setVisible(true);
        return d.choice;
    }

    /** With an account linked, start from something to improve; otherwise from the missing maps. */
    private static PlaylistRecipe defaultRecipe(Ctx ctx) {
        return ctx.state().hasAccounts()
                ? new PlaylistRecipe(SongFilter.Scope.ANY, 0, Double.POSITIVE_INFINITY, PlaylistRecipe.Installed.ALL,
                ScoreBook.PlayFilter.NOT_FULL_COMBO, 1, PlaylistRecipe.Order.EASIEST, 50)
                : new PlaylistRecipe(SongFilter.Scope.ANY, 0, Double.POSITIVE_INFINITY, PlaylistRecipe.Installed.MISSING,
                ScoreBook.PlayFilter.ANY, 1, PlaylistRecipe.Order.EASIEST, 50);
    }

    private static void addRow(JPanel form, int row, String label, JComponent control, String hint) {
        GridBagConstraints c = new GridBagConstraints();
        c.gridy = row * 2;
        c.gridx = 0;
        c.anchor = GridBagConstraints.LINE_START;
        c.insets = new Insets(row == 0 ? 0 : px(GAP), 0, 0, px(SECTION));
        form.add(Widgets.dim(label), c);
        c.gridx = 1;
        c.weightx = 1;
        c.fill = label.equals("Name") ? GridBagConstraints.HORIZONTAL : GridBagConstraints.NONE;
        c.insets = new Insets(row == 0 ? 0 : px(GAP), 0, 0, 0);
        form.add(control, c);
        if (hint != null) {
            c.gridy = row * 2 + 1;
            c.insets = new Insets(px(4), 0, 0, 0);
            c.fill = GridBagConstraints.NONE;
            form.add(Widgets.small(hint), c);
        }
    }

    // ---------------------------------------------------------------- state

    private void typed() {
        if (!name.isFocusOwner()) return; // our own update of the suggested name
        nameTyped = !name.getText().isBlank();
        updateButton();
    }

    private void changed() {
        update.restart();
    }

    private PlaylistRecipe recipe() {
        double max = ((Number) maxStars.getValue()).doubleValue();
        double acc = ((Number) accuracy.getValue()).doubleValue();
        return new PlaylistRecipe((SongFilter.Scope) scope.getSelectedItem(),
                ((Number) minStars.getValue()).doubleValue(), max >= Settings.NO_MAX_STARS ? Double.POSITIVE_INFINITY : max,
                PlaylistRecipe.Installed.values()[installed.selected()],
                play.isEnabled() ? (ScoreBook.PlayFilter) play.getSelectedItem() : ScoreBook.PlayFilter.ANY,
                accuracy.isEnabled() && acc < 100 ? acc / 100 : 1,
                (PlaylistRecipe.Order) order.getSelectedItem(), ((Number) limit.getValue()).intValue());
    }

    private void updatePreview() {
        PlaylistRecipe r = recipe();
        List<PlaylistRecipe.Pick> picks = r.build(ctx.state().songs(), ctx.state().scores(), ctx.state()::isInstalled);
        preview.clear();
        preview.addAll(picks);
        int missing = 0;
        int diffs = 0;
        for (PlaylistRecipe.Pick p : picks) {
            if (!ctx.state().isInstalled(p.song())) missing++;
            diffs += distinct(p.difficulties()).size();
        }
        if (!ctx.state().hasSongs()) {
            summary.setText("Sync the ranked lists first");
            summary.setForeground(Theme.WARNING);
        } else if (r.order() == PlaylistRecipe.Order.LOWEST_ACCURACY && !ctx.state().hasAccounts()) {
            summary.setText("Sorting by accuracy needs a linked account");
            summary.setForeground(Theme.WARNING);
        } else if (picks.isEmpty()) {
            summary.setText("No maps match");
            summary.setForeground(Theme.dim());
        } else {
            summary.setText(Format.plural(picks.size(), "map", "maps") + "  ·  " + Format.plural(diffs, "difficulty", "difficulties")
                    + "  ·  " + (!ctx.state().libraryScanned() ? "folder not scanned" : missing == 0 ? "all installed" : Format.count(missing) + " to download"));
            summary.setForeground(Theme.text());
        }
        if (!nameTyped) name.setText(suggestName(r));
        updateButton();
    }

    private void updateButton() {
        create.setEnabled(!preview.isEmpty() && !name.getText().isBlank());
        Widgets.restylePrimary(create);
    }

    private void finish() {
        if (!create.isEnabled()) return;
        choice = new Choice(name.getText().trim(), recipe(), download.isEnabled() && download.isSelected());
        dispose();
    }

    @Override
    public void dispose() {
        update.stop();
        super.dispose();
    }

    /**
     * E.g. "Not full combo, 6 to 9 stars" or "Missing maps". Plain text only: it becomes the title
     * in game, whose fonts may not have symbols like ★.
     */
    static String suggestName(PlaylistRecipe r) {
        List<String> parts = new ArrayList<>();
        if (r.play() != ScoreBook.PlayFilter.ANY) parts.add(r.play().toString());
        if (r.belowAccuracy() < 1) parts.add("Below " + Format.number(r.belowAccuracy() * 100) + "%");
        if (parts.isEmpty()) parts.add(r.installed() == PlaylistRecipe.Installed.MISSING ? "Missing maps"
                : r.installed() == PlaylistRecipe.Installed.INSTALLED ? "Installed maps" : "Ranked maps");
        if (r.minStars() > 0 && r.maxStars() != Double.POSITIVE_INFINITY) parts.add(Format.number(r.minStars())
                + " to " + Format.number(r.maxStars()) + " stars");
        else if (r.minStars() > 0) parts.add(Format.number(r.minStars()) + " stars and up");
        else if (r.maxStars() != Double.POSITIVE_INFINITY) parts.add("Up to " + Format.number(r.maxStars()) + " stars");
        switch (r.scope()) {
            case SCORESABER, SCORESABER_ONLY -> parts.add("ScoreSaber");
            case BEATLEADER, BEATLEADER_ONLY -> parts.add("BeatLeader");
            case BOTH -> parts.add("Both");
            default -> { }
        }
        return String.join(", ", parts);
    }

    /** The difficulties without the second copy of one ranked on both platforms. */
    static List<RankedDifficulty> distinct(List<RankedDifficulty> diffs) {
        Set<String> seen = new LinkedHashSet<>();
        List<RankedDifficulty> out = new ArrayList<>();
        for (RankedDifficulty d : diffs) if (seen.add(d.characteristic() + "/" + d.difficulty())) out.add(d);
        return out;
    }

    // ---------------------------------------------------------------- preview row

    /** Cover, name, then each chosen difficulty with its stars and your accuracy on it. */
    private final class PickRenderer extends JComponent implements ListCellRenderer<PlaylistRecipe.Pick> {
        private PlaylistRecipe.Pick pick;

        @Override
        public Component getListCellRendererComponent(JList<? extends PlaylistRecipe.Pick> l, PlaylistRecipe.Pick value,
                                                      int index, boolean isSelected, boolean focus) {
            pick = value;
            return this;
        }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = Theme.smooth((Graphics2D) g.create());
            int size = getHeight() - px(12);
            Widgets.paintCover(g2, ctx.covers().thumbnail(pick.song()), pick.song().hash(), px(8), px(6), size, px(8));
            int x = px(8) + size + px(12);
            int w = getWidth() - x - px(8);
            g2.setFont(Theme.font(Font.BOLD, 0));
            FontMetrics fm = g2.getFontMetrics();
            FontMetrics fm2 = g2.getFontMetrics(Theme.font(Font.PLAIN, -1));
            int top = (getHeight() - fm.getHeight() - fm2.getHeight()) / 2;
            g2.setColor(Theme.text());
            g2.drawString(Theme.ellipsize(pick.song().displayName(), fm, w), x, top + fm.getAscent());
            g2.setFont(Theme.font(Font.PLAIN, -1));
            g2.setColor(Theme.dim());
            g2.drawString(Theme.ellipsize(describe(pick), fm2, w), x, top + fm.getHeight() + fm2.getAscent());
            g2.dispose();
        }

        /** "Expert 7.12 ★ 91.40%  ·  Expert+ 9.80 ★ not played" */
        private String describe(PlaylistRecipe.Pick p) {
            List<String> parts = new ArrayList<>();
            for (RankedDifficulty d : p.difficulties()) {
                StringBuilder sb = new StringBuilder(d.displayName());
                if (!"Standard".equals(d.characteristic())) sb.append(" (").append(d.characteristic()).append(")");
                sb.append(d.platform() == io.github.marhotiewer.Platform.SCORESABER ? " SS " : " BL ");
                sb.append(d.stars() > 0 ? Format.stars(d.stars()) + " ★" : "– ★");
                if (ctx.state().scores().linked().contains(d.platform())) {
                    PlayerScore s = ctx.state().scores().score(p.song(), d);
                    sb.append(s == null ? ", not played" : s.hasAccuracy() ? ", " + Format.accuracy(s.accuracy()) + (s.fullCombo() ? " FC" : "") : ", played");
                }
                parts.add(sb.toString());
            }
            return String.join("   ·   ", parts);
        }
    }
}
