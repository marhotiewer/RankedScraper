package io.github.marhotiewer;

import javax.swing.JOptionPane;
import javax.swing.UIManager;
import java.awt.Desktop;
import java.awt.GraphicsEnvironment;
import java.lang.reflect.InvocationTargetException;
import java.net.URI;

/**
 * The jar's entry point. It is compiled for Java 8 (see pom.xml), so that even an old Java can
 * run it: on Java 21 or newer it starts the app ({@link Main}); on an older Java it explains what
 * is wrong instead of failing silently.
 *
 * <p>That matters on Windows, where double-clicking a jar uses the Java registered for .jar files,
 * often an old Java 8, while typing {@code java} in a terminal may use a newer one. Without this
 * class an old Java stops at once with an error in a console window that closes immediately.
 *
 * <p>Keep this file to Java 8 syntax and APIs only.
 */
public final class Launcher {

    static final int REQUIRED_JAVA = 21;
    private static final String DOWNLOAD = "https://adoptium.net/temurin/releases/?version=21";

    private Launcher() {
    }

    public static void main(String[] args) throws Throwable {
        String version = System.getProperty("java.version", "?");
        if (featureVersion(System.getProperty("java.specification.version", "")) >= REQUIRED_JAVA) {
            try {
                Class.forName("io.github.marhotiewer.Main").getMethod("main", String[].class).invoke(null, (Object) args);
            } catch (InvocationTargetException e) {
                throw e.getCause(); // the app's own error, not the reflection wrapper
            }
            return;
        }

        String message = "RankedScraper needs Java " + REQUIRED_JAVA + " or newer, but it was started with Java "
                + version + ".\n\nThat Java is in: " + System.getProperty("java.home", "?")
                + "\n\nInstall Java " + REQUIRED_JAVA + " (free, from adoptium.net) and start RankedScraper again."
                + "\nIf Java " + REQUIRED_JAVA + " is already installed, right-click RankedScraper.jar, choose"
                + "\nOpen with, and pick javaw.exe in that Java's bin folder.";
        System.err.println(message);
        if (!GraphicsEnvironment.isHeadless()) showDialog(message);
        System.exit(1);
    }

    /** "1.8" → 8, "11" → 11, "21" → 21; 0 if unknown. */
    static int featureVersion(String specification) {
        String s = specification.startsWith("1.") ? specification.substring(2) : specification;
        int end = 0;
        while (end < s.length() && Character.isDigit(s.charAt(end))) end++;
        try {
            return end == 0 ? 0 : Integer.parseInt(s.substring(0, end));
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private static void showDialog(String message) {
        try {
            UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName());
        } catch (Exception ignored) {
            // the default look is fine
        }
        Object[] options = {"Get Java " + REQUIRED_JAVA, "Close"};
        int choice = JOptionPane.showOptionDialog(null, message, "RankedScraper needs a newer Java",
                JOptionPane.DEFAULT_OPTION, JOptionPane.WARNING_MESSAGE, null, options, options[0]);
        if (choice == 0) {
            try {
                Desktop.getDesktop().browse(new URI(DOWNLOAD));
            } catch (Exception e) {
                JOptionPane.showMessageDialog(null, "Open this page in your browser:\n" + DOWNLOAD,
                        "RankedScraper", JOptionPane.INFORMATION_MESSAGE);
            }
        }
    }
}
