package io.github.marhotiewer.gui;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.json.JsonMapper;
import io.github.marhotiewer.AppPaths;
import io.github.marhotiewer.HashCache;
import io.github.marhotiewer.Platform;
import io.github.marhotiewer.SongBatchDownloader;
import io.github.marhotiewer.SongFilter;

import java.awt.Rectangle;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Supplier;
import java.util.prefs.BackingStoreException;
import java.util.prefs.Preferences;

/**
 * The user's GUI settings, kept in {@code settings.json} in the app data folder, so deleting that
 * folder resets the whole app. Reads come from memory; every change is written straight away.
 * Settings of older versions, which lived in Java {@link Preferences} (the registry on Windows),
 * are moved into the file the first time.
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

    private static final JsonMapper JSON = new JsonMapper();
    /** Where versions before 2.1 kept the settings. */
    private static final String LEGACY_NODE = "io/github/marhotiewer";

    private static final String SONGS_DIR = "songsDir";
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

    private final Path file;
    private final Map<String, String> values = new TreeMap<>();

    Settings() {
        this(AppPaths.settingsFile(), Preferences::userRoot);
    }

    /** Settings in {@code file}; when it does not exist yet, older settings under {@code legacyRoot} are moved in. */
    Settings(Path file, Supplier<Preferences> legacyRoot) {
        this.file = file;
        if (Files.exists(file)) {
            try {
                Map<String, String> read = JSON.readValue(file.toFile(), new TypeReference<>() { });
                if (read != null) read.forEach((k, v) -> { if (k != null && v != null) values.put(k, v); });
            } catch (IOException e) {
                System.err.println("Could not read " + file + ", using default settings: " + e.getMessage());
            }
        } else if (legacyRoot != null) {
            moveLegacy(legacyRoot.get());
        }
    }

    private void moveLegacy(Preferences root) {
        try {
            if (root == null) return;
            if (!root.nodeExists(LEGACY_NODE)) return;
            Preferences node = root.node(LEGACY_NODE);
            for (String key : node.keys()) {
                String v = node.get(key, null);
                if (v != null) values.put(key, v);
            }
            if (values.isEmpty()) return;
            save(); // throws if the file can't be written, and then the old settings stay where they are
            node.removeNode();
            root.flush();
            // drop the parent nodes too ("io/github") when nothing else uses them
            for (String parent : new String[] {"io/github", "io"}) {
                Preferences p = root.node(parent);
                if (p.keys().length > 0 || p.childrenNames().length > 0) break;
                p.removeNode();
                root.flush(); // the next parent only sees the removal once it is written
            }
        } catch (BackingStoreException | IOException | IllegalStateException e) {
            System.err.println("Could not move the old settings: " + e.getMessage());
        }
    }

    private String get(String key, String fallback) {
        return values.getOrDefault(key, fallback);
    }

    private boolean getBoolean(String key, boolean fallback) {
        String v = values.get(key);
        return v == null ? fallback : Boolean.parseBoolean(v);
    }

    private int getInt(String key, int fallback) {
        try {
            return Integer.parseInt(values.get(key));
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    private double getDouble(String key, double fallback) {
        try {
            String v = values.get(key);
            return v == null ? fallback : Double.parseDouble(v);
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    private void put(String key, Object value) {
        putAll(Map.of(key, String.valueOf(value)));
    }

    private void putAll(Map<String, String> changes) {
        if (changes.entrySet().stream().allMatch(e -> e.getValue().equals(values.get(e.getKey())))) return;
        values.putAll(changes);
        trySave();
    }

    private void remove(String... keys) {
        boolean changed = false;
        for (String k : keys) changed |= values.remove(k) != null;
        if (changed) trySave();
    }

    private void trySave() {
        try {
            save();
        } catch (IOException e) {
            System.err.println("Could not save the settings to " + file + ": " + e.getMessage());
        }
    }

    private void save() throws IOException {
        HashCache.writeAtomically(file, JSON.writerWithDefaultPrettyPrinter().writeValueAsBytes(values));
    }

    /** The songs folder, or null if none is set or it is not a valid path. */
    Path songsDir() {
        return parsePath(get(SONGS_DIR, ""));
    }

    void setSongsDir(Path dir) {
        put(SONGS_DIR, dir == null ? "" : dir.toString());
    }

    /** The Playlists folder, or null if none is chosen yet. */
    Path playlistsDir() {
        return parsePath(get(PLAYLISTS_DIR, ""));
    }

    void setPlaylistsDir(Path dir) {
        put(PLAYLISTS_DIR, dir == null ? "" : dir.toString());
    }

    int parallel() {
        return Math.clamp(getInt(PARALLEL, SongBatchDownloader.DEFAULT_PARALLEL), 1, SongBatchDownloader.MAX_PARALLEL);
    }

    void setParallel(int n) {
        put(PARALLEL, Math.clamp(n, 1, SongBatchDownloader.MAX_PARALLEL));
    }

    /** Which ranked maps "Download missing" downloads. */
    SongFilter downloadFilter() {
        SongFilter.Scope scope;
        try {
            scope = SongFilter.Scope.valueOf(get(SCOPE, SongFilter.Scope.ANY.name()));
        } catch (IllegalArgumentException e) {
            scope = SongFilter.Scope.ANY;
        }
        double min = getDouble(MIN_STARS, 0);
        double max = getDouble(MAX_STARS, NO_MAX_STARS);
        return new SongFilter("", scope, min, max >= NO_MAX_STARS ? Double.POSITIVE_INFINITY : max);
    }

    void setDownloadFilter(SongFilter.Scope scope, double minStars, double maxStars) {
        putAll(Map.of(SCOPE, scope.name(),
                MIN_STARS, String.valueOf(Math.max(0, minStars)),
                MAX_STARS, String.valueOf(Math.min(NO_MAX_STARS, maxStars))));
    }

    Theme theme() {
        try {
            return Theme.valueOf(get(THEME, Theme.DARK.name()));
        } catch (IllegalArgumentException e) {
            return Theme.DARK;
        }
    }

    void setTheme(Theme theme) {
        put(THEME, theme.name());
    }

    Accent accent() {
        try {
            return Accent.valueOf(get(ACCENT, Accent.VIOLET.name()));
        } catch (IllegalArgumentException e) {
            return Accent.VIOLET;
        }
    }

    void setAccent(Accent accent) {
        put(ACCENT, accent.name());
    }

    /** Sync at startup when the saved list is older than 12 hours. */
    boolean autoSync() {
        return getBoolean(AUTO_SYNC, false);
    }

    void setAutoSync(boolean on) {
        put(AUTO_SYNC, on);
    }

    /** Keep a playlist of every ranked map up to date in the Playlists folder. */
    boolean autoPlaylist() {
        return getBoolean(AUTO_PLAYLIST, false);
    }

    void setAutoPlaylist(boolean on) {
        put(AUTO_PLAYLIST, on);
    }

    /** The linked player id on this platform, or null. */
    String playerId(Platform platform) {
        String id = get(PLAYER + platform.name(), "");
        return id.isBlank() ? null : id;
    }

    /** The linked player's name as last seen ("" if none). */
    String playerName(Platform platform) {
        return get(PLAYER_NAME + platform.name(), "");
    }

    /** Links a player, or unlinks with null. */
    void setPlayer(Platform platform, String id, String name) {
        if (id == null || id.isBlank()) {
            remove(PLAYER + platform.name(), PLAYER_NAME + platform.name());
        } else {
            putAll(Map.of(PLAYER + platform.name(), id, PLAYER_NAME + platform.name(), name == null ? "" : name));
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
        String[] p = get(WINDOW, "").split(",");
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
        putAll(Map.of(WINDOW, r.x + "," + r.y + "," + r.width + "," + r.height,
                MAXIMIZED, String.valueOf(maximized)));
    }

    boolean maximized() {
        return getBoolean(MAXIMIZED, false);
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
