package io.github.marhotiewer;

import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.Locale;

/**
 * Where the app keeps its own files (settings, ranked list cache, hash cache, cover thumbnails):
 * {@code %APPDATA%\RankedScraper} on Windows, {@code ~/Library/Application Support/RankedScraper}
 * on macOS and {@code $XDG_DATA_HOME/RankedScraper} (default {@code ~/.local/share}) elsewhere.
 * The system property {@code rankedscraper.home} overrides it (used by tests).
 */
public final class AppPaths {

    private static final String NAME = "RankedScraper";

    private AppPaths() {
    }

    public static Path dataDir() {
        String override = System.getProperty("rankedscraper.home");
        if (override != null && !override.isBlank()) return Path.of(override).toAbsolutePath();

        String home = System.getProperty("user.home", ".");
        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        try {
            if (os.contains("win")) {
                String appData = System.getenv("APPDATA");
                return (appData != null && !appData.isBlank() ? Path.of(appData) : Path.of(home, "AppData", "Roaming"))
                        .resolve(NAME);
            }
            if (os.contains("mac")) return Path.of(home, "Library", "Application Support", NAME);
            String xdg = System.getenv("XDG_DATA_HOME");
            return (xdg != null && !xdg.isBlank() ? Path.of(xdg) : Path.of(home, ".local", "share")).resolve(NAME);
        } catch (InvalidPathException e) {
            return Path.of(home, "." + NAME.toLowerCase(Locale.ROOT));
        }
    }

    public static Path rankedListFile() {
        return dataDir().resolve("ranked-list.json");
    }

    public static Path hashCacheFile() {
        return dataDir().resolve("hash-cache.json");
    }

    public static Path scoresFile() {
        return dataDir().resolve("player-scores.json");
    }

    /** The app's settings (folders, linked accounts, theme...). */
    public static Path settingsFile() {
        return dataDir().resolve("settings.json");
    }

    public static Path coverCacheDir() {
        return dataDir().resolve("covers");
    }

    /** How RankedScraper introduces itself to the sites it reads, e.g. "RankedScraper/2.1.0". */
    public static final String USER_AGENT = "RankedScraper/" + version();

    /** The app version from the jar manifest, or "dev" when run from an IDE. */
    public static String version() {
        String v = AppPaths.class.getPackage().getImplementationVersion();
        return v == null || v.isBlank() ? "dev" : v;
    }
}
