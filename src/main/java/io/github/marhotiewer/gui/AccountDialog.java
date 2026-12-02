package io.github.marhotiewer.gui;

import io.github.marhotiewer.Platform;
import io.github.marhotiewer.PlayerApi;
import io.github.marhotiewer.PlayerProfile;

import javax.swing.BorderFactory;
import javax.swing.DefaultListModel;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JDialog;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTextField;
import javax.swing.KeyStroke;
import javax.swing.ListCellRenderer;
import javax.swing.ListSelectionModel;
import javax.swing.SwingUtilities;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Window;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.List;

import static io.github.marhotiewer.gui.Theme.GAP;
import static io.github.marhotiewer.gui.Theme.MARGIN;
import static io.github.marhotiewer.gui.Theme.SECTION;
import static io.github.marhotiewer.gui.Theme.px;

/**
 * Finds a player on one platform by name, profile link or id, and returns the one you pick.
 * Every result shows name, rank and pp, so you can check it is really you before linking.
 */
@SuppressWarnings("serial") // Swing components are never serialized here
final class AccountDialog extends JDialog {

    private final Platform platform;
    private final JTextField query = new JTextField(28);
    private final DefaultListModel<PlayerProfile> results = new DefaultListModel<>();
    private final JList<PlayerProfile> list = new JList<>(results);
    private final JLabel status = Widgets.small(" ");
    private final JButton search;
    private final JButton link;
    private PlayerProfile chosen;
    private Thread running;
    private int generation; // ignores results of an older search

    private AccountDialog(Window owner, Platform platform, String initial) {
        super(owner, "Link your " + platform.displayName() + " account", ModalityType.APPLICATION_MODAL);
        this.platform = platform;
        setDefaultCloseOperation(DISPOSE_ON_CLOSE);

        query.setText(initial);
        query.putClientProperty("JTextField.placeholderText", "Your player name, profile link or player ID");
        query.putClientProperty("JTextField.showClearButton", true);
        search = Widgets.button("Search", Icons.of(Icons.Kind.SEARCH, 16), this::search);
        link = Widgets.primary("Link account", Icons.of(Icons.Kind.CHECK, 16, Color.WHITE), this::choose);
        link.setEnabled(false);
        JButton cancel = Widgets.button("Cancel", null, this::dispose);

        list.setCellRenderer(new ProfileRenderer());
        list.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        list.setFixedCellHeight(px(48));
        list.addListSelectionListener(e -> link.setEnabled(list.getSelectedValue() != null));
        list.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                if (e.getClickCount() == 2 && list.getSelectedValue() != null) choose();
            }
        });
        JScrollPane scroll = new JScrollPane(list);
        scroll.setBorder(BorderFactory.createLineBorder(Theme.border()));
        scroll.setPreferredSize(new Dimension(px(460), px(240)));

        JLabel intro = Widgets.dim("<html>Scores are public, so no password is needed. Search for your name, or paste your "
                + platform.displayName() + " profile link.</html>");
        JPanel searchRow = Widgets.transparent(new BorderLayout(px(GAP), 0));
        searchRow.add(query, BorderLayout.CENTER);
        searchRow.add(search, BorderLayout.EAST);

        JPanel top = Widgets.transparent(new BorderLayout(0, px(SECTION - 4)));
        top.add(intro, BorderLayout.NORTH);
        top.add(searchRow, BorderLayout.CENTER);

        JPanel bottom = Widgets.transparent(new BorderLayout(px(SECTION), 0));
        bottom.add(status, BorderLayout.CENTER);
        bottom.add(Widgets.row(GAP, cancel, link), BorderLayout.EAST);

        JPanel content = new JPanel(new BorderLayout(0, px(SECTION)));
        content.setBorder(Theme.pad(MARGIN));
        content.add(top, BorderLayout.NORTH);
        content.add(scroll, BorderLayout.CENTER);
        content.add(bottom, BorderLayout.SOUTH);
        setContentPane(content);

        getRootPane().setDefaultButton(search); // Enter in the field searches
        getRootPane().registerKeyboardAction(e -> dispose(),
                KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0), JComponent.WHEN_IN_FOCUSED_WINDOW);
        pack();
        setMinimumSize(getSize());
        setLocationRelativeTo(owner);
        if (!initial.isBlank()) SwingUtilities.invokeLater(this::search);
    }

    /** Shows the dialog; returns the chosen player, or null if cancelled. */
    static PlayerProfile pick(Component parent, Platform platform, String initial) {
        Window owner = parent instanceof Window w ? w : SwingUtilities.getWindowAncestor(parent);
        AccountDialog d = new AccountDialog(owner, platform, initial == null ? "" : initial);
        d.setVisible(true);
        return d.chosen;
    }

    @Override
    public void dispose() {
        if (running != null) running.interrupt();
        super.dispose();
    }

    private void choose() {
        chosen = list.getSelectedValue();
        if (chosen != null) dispose();
    }

    private void search() {
        String text = query.getText().trim();
        if (text.isEmpty()) return;
        if (running != null) running.interrupt();
        int mine = ++generation;
        results.clear();
        link.setEnabled(false);
        status.setText("Searching " + platform.displayName() + "…");
        running = Thread.ofVirtual().start(() -> {
            try (PlayerApi api = new PlayerApi()) {
                List<PlayerProfile> found = api.find(platform, text);
                SwingUtilities.invokeLater(() -> {
                    if (mine != generation) return;
                    found.forEach(results::addElement);
                    status.setText(found.isEmpty() ? "No player found. Check the spelling, or paste your profile link."
                            : found.size() == 1 ? "Is this you? Choose Link account." : Format.plural(found.size(), "player", "players") + " found");
                    if (!found.isEmpty()) list.setSelectedIndex(0);
                });
            } catch (InterruptedException e) {
                // a newer search or the dialog closed
            } catch (Exception e) {
                String message = Controller.describe(e);
                SwingUtilities.invokeLater(() -> {
                    if (mine == generation) status.setText("Could not search: " + message);
                });
            }
        });
    }

    /** Name in bold, then rank, country rank, pp and average accuracy. */
    private static final class ProfileRenderer extends JComponent implements ListCellRenderer<PlayerProfile> {
        private PlayerProfile profile;
        private boolean selected;
        private JList<?> list;

        @Override
        public Component getListCellRendererComponent(JList<? extends PlayerProfile> l, PlayerProfile value, int index,
                                                      boolean isSelected, boolean focus) {
            profile = value;
            selected = isSelected;
            list = l;
            return this;
        }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = Theme.smooth((Graphics2D) g.create());
            if (selected) {
                g2.setColor(list.getSelectionBackground());
                g2.fillRect(0, 0, getWidth(), getHeight());
            }
            int x = px(12);
            g2.setFont(Theme.font(Font.BOLD, 0));
            FontMetrics fm = g2.getFontMetrics();
            g2.setFont(Theme.font(Font.PLAIN, -1));
            FontMetrics fm2 = g2.getFontMetrics();
            int top = (getHeight() - fm.getHeight() - fm2.getHeight()) / 2;
            g2.setFont(Theme.font(Font.BOLD, 0));
            g2.setColor(selected ? list.getSelectionForeground() : Theme.text());
            g2.drawString(Theme.ellipsize(profile.name() + (profile.country().isEmpty() ? "" : "  ·  " + profile.country()),
                    fm, getWidth() - 2 * x), x, top + fm.getAscent());
            g2.setFont(Theme.font(Font.PLAIN, -1));
            g2.setColor(selected ? list.getSelectionForeground() : Theme.dim());
            g2.drawString(Theme.ellipsize(describe(profile), fm2, getWidth() - 2 * x), x, top + fm.getHeight() + fm2.getAscent());
            g2.dispose();
        }
    }

    /** "#45 global · #2 in JP · 17,487 pp · 95.79% · ID 2429…" */
    static String describe(PlayerProfile p) {
        StringBuilder sb = new StringBuilder();
        sb.append(p.rank() > 0 ? "#" + Format.count(p.rank()) + " global" : "Unranked");
        if (p.countryRank() > 0 && !p.country().isEmpty()) sb.append("  ·  #").append(Format.count(p.countryRank())).append(" in ").append(p.country());
        if (p.pp() > 0) sb.append("  ·  ").append(Format.count(Math.round(p.pp()))).append(" pp");
        if (p.averageRankedAccuracy() > 0) sb.append("  ·  ").append(Format.accuracy(p.averageRankedAccuracy()));
        sb.append("  ·  ID ").append(p.id());
        return sb.toString();
    }
}
