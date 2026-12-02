package io.github.marhotiewer.gui;

import javax.swing.JPanel;
import java.awt.BorderLayout;

/** One page of the main window, shown when its sidebar entry is chosen. */
@SuppressWarnings("serial") // Swing components are never serialized here
abstract class Page extends JPanel {

    protected final Ctx ctx;

    Page(Ctx ctx) {
        super(new BorderLayout());
        this.ctx = ctx;
        setOpaque(false);
    }

    abstract String title();

    /** A short line under the title, or "". */
    String subtitle() {
        return "";
    }

    /** The page became visible. */
    void shown() {
    }
}
