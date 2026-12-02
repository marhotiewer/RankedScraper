package io.github.marhotiewer.gui;

import io.github.marhotiewer.Platform;
import io.github.marhotiewer.SongBatchDownloader;
import io.github.marhotiewer.SongFilter;

import java.awt.Rectangle;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.prefs.Preferences;

/**
 * The user's GUI settings, stored with {@link Preferences} (the registry on Windows, a plist on
 * macOS, a file in the home folder on Linux). Reads and writes go straight to the store.
 */
final class Settings {

    enum Theme { DARK, LIGHT }

    /** Accent colors offered in the settings. */
    enum Accent {
        VIOLET("Violet", 0x8B5CF6), BLUE("Blue", 0x3B82F6), TEAL("Teal", 0x14B8A6),
        GREEN("Green", 0x22C55E), ORANGE("Orange", 0xF59E0B), PINK("Pink", 0xEC4899);

        final String label;
        final int rgb;

        Accent(String label, int rgb) {
            this.label = label;
            this.rgb = rgb;
        }
    }

    /** Stars above this mean "no upper limit" in the star spinners. */
    static final double NO_MAX_STARS = 20;

    private static final String SONGS_DIR = "songsDir"; // same key as version 1, so the folder carries over
    private static final String PLAYLISTS_DIR = "playlistsDir";
    private static final String PARALLEL = "parallelDownloads";
    private static final String SCOPE = "downloadScope";
    private static final String MIN_STARS = "downloadMinStars";
    private static final String MAX_STARS = "downloadMaxStars";
    private static final String THEME = "theme";
    private static final String ACCENT = "accent";
    private static final String AUTO_SYNC = "autoSync";
    private static final String AUTO_PLAYLIST = "autoPlaylist";
    private static final String PLAYER = "player.";      // + platform name: the linked player id
    private static final String PLAYER_NAME = "playerName.";
    private static final String WINDOW = "window";
    private static final String MAXIMIZED = "maximized";

    private final Preferences prefs;

    Settings() {
        // the package of version 1, so existing settings are kept
        this(Preferences.userRoot().node("io/github/marhotiewer"));
    }

    Settings(Preferences prefs) {
        this.prefs = prefs;
    }

    /** The songs folder, or null if none is set or it is not a valid path. */
    Path songsDir() {
        return parsePath(prefs.get(SONGS_DIR, ""));
    }

    void setSongsDir(Path dir) {
        prefs.put(SONGS_DIR, dir == null ? "" : dir.toString());
    }

    /** The playlists folder chosen by the user, or null for automatic. */
    Path playlistsDir() {
        return parsePath(prefs.get(PLAYLISTS_DIR, ""));
    }

    void setPlaylistsDir(Path dir) {
        prefs.put(PLAYLISTS_DIR, dir == null ? "" : dir.toString());
    }

    int parallel() {
        return Math.clamp(prefs.getInt(PARALLEL, SongBatchDownloader.DEFAULT_PARALLEL), 1, SongBatchDownloader.MAX_PARALLEL);
    }

    void setParallel(int n) {
        prefs.putInt(PARALLEL, Math.clamp(n, 1, SongBatchDownloader.MAX_PARALLEL));
    }

    /** Which ranked maps "Download missing" downloads. */
    SongFilter downloadFilter() {
        SongFilter.Scope scope;
        try {
            scope = SongFilter.Scope.valueOf(prefs.get(SCOPE, SongFilter.Scope.ANY.name()));
        } catch (IllegalArgumentException e) {
            scope = SongFilter.Scope.ANY;
        }
        double min = prefs.getDouble(MIN_STARS, 0);
        double max = prefs.getDouble(MAX_STARS, NO_MAX_STARS);
        return new SongFilter("", scope, min, max >= NO_MAX_STARS ? Double.POSITIVE_INFINITY : max);
    }

    void setDownloadFilter(SongFilter.Scope scope, double minStars, double maxStars) {
        prefs.put(SCOPE, scope.name());
        prefs.putDouble(MIN_STARS, Math.max(0, minStars));
        prefs.putDouble(MAX_STARS, Math.min(NO_MAX_STARS, maxStars));
    }

    Theme theme() {
        try {
            return Theme.valueOf(prefs.get(THEME, Theme.DARK.name()));
        } catch (IllegalArgumentException e) {
            return Theme.DARK;
        }
    }

    void setTheme(Theme theme) {
        prefs.put(THEME, theme.name());
    }

    Accent accent() {
        try {
            return Accent.valueOf(prefs.get(ACCENT, Accent.VIOLET.name()));
        } catch (IllegalArgumentException e) {
            return Accent.VIOLET;
        }
    }

    void setAccent(Accent accent) {
        prefs.put(ACCENT, accent.name());
    }

    /** Sync at startup when the saved list is older than 12 hours. */
    boolean autoSync() {
        return prefs.getBoolean(AUTO_SYNC, false);
    }

    void setAutoSync(boolean on) {
        prefs.putBoolean(AUTO_SYNC, on);
    }

    /** Keep a playlist of every ranked map up to date in the Playlists folder. */
    boolean autoPlaylist() {
        return prefs.getBoolean(AUTO_PLAYLIST, false);
    }

    void setAutoPlaylist(boolean on) {
        prefs.putBoolean(AUTO_PLAYLIST, on);
    }

    /** The linked player id on this platform, or null. */
    String playerId(Platform platform) {
        String id = prefs.get(PLAYER + platform.name(), "");
        return id.isBlank() ? null : id;
    }

    /** The linked player's name as last seen ("" if none). */
    String playerName(Platform platform) {
        return prefs.get(PLAYER_NAME + platform.name(), "");
    }

    /** Links a player, or unlinks with null. */
    void setPlayer(Platform platform, String id, String name) {
        if (id == null || id.isBlank()) {
            prefs.remove(PLAYER + platform.name());
            prefs.remove(PLAYER_NAME + platform.name());
        } else {
            prefs.put(PLAYER + platform.name(), id);
            prefs.put(PLAYER_NAME + platform.name(), name == null ? "" : name);
        }
    }

    /** The platforms with a linked player. */
    java.util.Set<Platform> linkedPlatforms() {
        java.util.Set<Platform> set = java.util.EnumSet.noneOf(Platform.class);
        for (Platform p : Platform.values()) if (playerId(p) != null) set.add(p);
        return set;
    }

    /** The last window bounds (unscaled screen pixels), or null. */
    Rectangle windowBounds() {
        String[] p = prefs.get(WINDOW, "").split(",");
        if (p.length != 4) return null;
        try {
            Rectangle r = new Rectangle(Integer.parseInt(p[0]), Integer.parseInt(p[1]),
                    Integer.parseInt(p[2]), Integer.parseInt(p[3]));
            return r.width > 200 && r.height > 200 ? r : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    void setWindowBounds(Rectangle r, boolean maximized) {
        prefs.put(WINDOW, r.x + "," + r.y + "," + r.width + "," + r.height);
        prefs.putBoolean(MAXIMIZED, maximized);
    }

    boolean maximized() {
        return prefs.getBoolean(MAXIMIZED, false);
    }

    static Path parsePath(String text) {
        if (text == null || text.isBlank()) return null;
        try {
            return Path.of(text.trim()).toAbsolutePath().normalize();
        } catch (InvalidPathException e) {
            return null;
        }
    }
}
