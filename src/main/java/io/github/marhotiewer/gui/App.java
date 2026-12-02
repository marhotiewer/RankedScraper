package io.github.marhotiewer.gui;

import com.formdev.flatlaf.FlatLaf;
import com.formdev.flatlaf.FlatSystemProperties;
import com.formdev.flatlaf.fonts.inter.FlatInterFont;
import com.formdev.flatlaf.themes.FlatMacDarkLaf;
import com.formdev.flatlaf.themes.FlatMacLightLaf;

import javax.swing.SwingUtilities;
import javax.swing.UIManager;
import javax.swing.UnsupportedLookAndFeelException;
import javax.swing.plaf.DimensionUIResource;
import java.awt.Color;
import java.awt.Insets;
import java.awt.Window;
import java.util.Map;

import static io.github.marhotiewer.gui.Theme.px;

/** Starts the GUI: theme, font, then the main window. */
public final class App {

    private static Settings settings;
    private static MainFrame frame;

    private App() {
    }

    /** Sets up the look and shows the main window. Safe to call from any thread. */
    public static void open() {
        if (skipNativeLibrary(Runtime.version().feature(), nativeAccessEnabled())) {
            // Without native access, FlatLaf loading its native library makes Java print a warning.
            // Skip it instead: everything still works, only the dark Windows title bar is lost.
            System.setProperty(FlatSystemProperties.USE_NATIVE_LIBRARY, "false");
        }
        System.setProperty("apple.awt.application.name", "RankedScraper"); // the macOS menu bar
        // anything unexpected also lands in the Activity log, where people can see and report it
        Thread.setDefaultUncaughtExceptionHandler((thread, e) -> {
            e.printStackTrace();
            SwingUtilities.invokeLater(() -> {
                if (frame != null) frame.reportUnexpected(e);
            });
        });
        SwingUtilities.invokeLater(() -> {
            settings = new Settings();
            System.setProperty("apple.awt.application.appearance",
                    settings.theme() == Settings.Theme.DARK ? "NSAppearanceNameDarkAqua" : "NSAppearanceNameAqua");
            installFont();
            setLookAndFeel(settings.theme(), settings.accent());
            frame = new MainFrame(settings);
            frame.setVisible(true);
            frame.start();
        });
    }

    /** Switches theme and accent everywhere, and remembers the choice. Swing thread only. */
    static void applyTheme(Settings.Theme theme, Settings.Accent accent) {
        settings.setTheme(theme);
        settings.setAccent(accent);
        setLookAndFeel(theme, accent);
        FlatLaf.updateUI();
        for (Window w : Window.getWindows()) {
            if (w instanceof javax.swing.RootPaneContainer c) { // the macOS title bar follows the theme
                c.getRootPane().putClientProperty("apple.awt.windowAppearance",
                        theme == Settings.Theme.DARK ? "NSAppearanceNameDarkAqua" : "NSAppearanceNameAqua");
            }
            w.repaint();
        }
        if (frame != null) frame.themeChanged();
    }

    private static void installFont() {
        try {
            FlatInterFont.install();
            FlatLaf.setPreferredFontFamily(FlatInterFont.FAMILY);
            FlatLaf.setPreferredLightFontFamily(FlatInterFont.FAMILY_LIGHT);
            FlatLaf.setPreferredSemiboldFontFamily(FlatInterFont.FAMILY_SEMIBOLD);
        } catch (RuntimeException | LinkageError e) {
            // keep the system font
        }
    }

    private static void setLookAndFeel(Settings.Theme theme, Settings.Accent accent) {
        Color accentColor = new Color(accent.rgb);
        Theme.setAccent(accentColor);
        FlatLaf.setGlobalExtraDefaults(Map.of("@accentColor", Widgets.hex(accentColor)));
        boolean ok = theme == Settings.Theme.DARK ? FlatMacDarkLaf.setup() : FlatMacLightLaf.setup();
        if (!ok) {
            try {
                UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName());
            } catch (ReflectiveOperationException | UnsupportedLookAndFeelException ignored) {
                // keep the default look and feel
            }
            return;
        }
        UIManager.put("ProgressBar.horizontalSize", new DimensionUIResource(px(146), px(6)));
        UIManager.put("ProgressBar.arc", px(6));
        UIManager.put("ScrollBar.width", px(10));
        UIManager.put("ScrollBar.thumbArc", 999);
        UIManager.put("ScrollBar.thumbInsets", new Insets(2, 2, 2, 2));
        UIManager.put("ScrollBar.track", new javax.swing.plaf.ColorUIResource(Theme.card()));
        // Focus rings are drawn inside controls instead of around them. An outer ring needs invisible
        // margin around every field and button, which would put their visible edges a few pixels
        // inside the edges of cards and labels; this way everything lines up exactly.
        UIManager.put("Component.focusWidth", 0);
        UIManager.put("Component.innerFocusWidth", 1);
        UIManager.put("Button.innerFocusWidth", 1);
        UIManager.put("Button.arc", px(10));
        UIManager.put("Component.arc", px(10));
        UIManager.put("TextComponent.arc", px(10));
        UIManager.put("Table.selectionArc", px(10));
        UIManager.put("Table.selectionInsets", new Insets(0, 0, 0, 0));
        UIManager.put("TableHeader.separatorColor", new javax.swing.plaf.ColorUIResource(Theme.card()));
        UIManager.put("TableHeader.bottomSeparatorColor", new javax.swing.plaf.ColorUIResource(Theme.border()));
        UIManager.put("TableHeader.background", new javax.swing.plaf.ColorUIResource(Theme.card()));
        UIManager.put("Table.background", new javax.swing.plaf.ColorUIResource(Theme.card()));
        UIManager.put("TitlePane.unifiedBackground", true);
        UIManager.put("ToolTip.border", javax.swing.BorderFactory.createEmptyBorder(px(6), px(8), px(6), px(8)));
    }

    /**
     * Whether to keep FlatLaf from loading its native library (which gives the dark Windows title
     * bar). Only Java 24 and newer warn about loading native code without native access; older
     * versions load it silently, even though they report native access as disabled (Java 21 has no
     * way to enable it from the jar's manifest).
     */
    static boolean skipNativeLibrary(int javaVersion, boolean nativeAccessEnabled) {
        return javaVersion >= 24 && !nativeAccessEnabled;
    }

    /**
     * Whether native access is enabled: true when started with --enable-native-access=ALL-UNNAMED
     * or, on Java 22+, from the jar (its manifest enables it). Uses reflection because
     * Module.isNativeAccessEnabled() is not a regular API before Java 22.
     */
    private static boolean nativeAccessEnabled() {
        try {
            return (boolean) Module.class.getMethod("isNativeAccessEnabled").invoke(App.class.getModule());
        } catch (ReflectiveOperationException | RuntimeException e) {
            return true;
        }
    }
}
