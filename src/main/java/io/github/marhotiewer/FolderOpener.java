package io.github.marhotiewer;

import java.awt.Desktop;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;

/**
 * Opens a folder in the system file manager (Explorer, Finder, or the Linux desktop's default).
 *
 * <p>Uses {@link Desktop} where supported and falls back to {@code explorer}, {@code open} or
 * {@code xdg-open}. May block briefly, so call it off the UI thread. No dependencies.
 */
public final class FolderOpener {

    private FolderOpener() {
    }

    /** @throws IOException if the folder does not exist or no file manager could be started */
    public static void open(Path folder) throws IOException {
        if (!Files.isDirectory(folder)) {
            throw new IOException("Folder no longer exists: " + folder);
        }

        if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.OPEN)) {
            try {
                Desktop.getDesktop().open(folder.toFile());
                return;
            } catch (IOException | UnsupportedOperationException | SecurityException ignored) {
                // fall back to the platform command below
            }
        }

        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        String command = os.contains("win") ? "explorer" : os.contains("mac") ? "open" : "xdg-open";
        new ProcessBuilder(command, folder.toAbsolutePath().toString())
                .redirectErrorStream(true)
                .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                .start();
    }
}
