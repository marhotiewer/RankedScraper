package io.github.marhotiewer;

import io.github.marhotiewer.gui.App;

import java.awt.GraphicsEnvironment;

/** Starts RankedScraper, a desktop app: double-click the jar, or run {@code java -jar RankedScraper.jar}. */
public final class Main {

    private Main() {
    }

    public static void main(String[] args) {
        if (GraphicsEnvironment.isHeadless()) {
            System.err.println("RankedScraper is a desktop app and needs a screen to show its window.");
            System.exit(1);
        }
        App.open(); // the app exits when its window is closed
    }
}
