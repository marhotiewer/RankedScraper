package io.github.marhotiewer;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Finds Beat Saber installs (Steam, including every Steam library, and Oculus/Meta) and their
 * {@code CustomLevels} songs folder. Only reads files; never fails, at worst finds nothing.
 */
public final class BeatSaberLocator {

    private static final String DATA = "Beat Saber_Data";
    private static final String LEVELS = "CustomLevels";
    private static final Pattern VDF_PATH = Pattern.compile("\"path\"\\s+\"((?:[^\"\\\\]|\\\\.)*)\"");

    private BeatSaberLocator() {
    }

    /** The CustomLevels folders of every Beat Saber install found, most likely first. */
    public static List<Path> findSongFolders() {
        Set<Path> found = new LinkedHashSet<>();
        for (Path game : candidateGameDirs()) {
            if (Files.isDirectory(game.resolve(DATA))) found.add(game.resolve(DATA).resolve(LEVELS));
        }
        return List.copyOf(found);
    }

    /**
     * The Playlists folder that belongs to a songs folder ({@code <game>/Playlists} for
     * {@code <game>/Beat Saber_Data/CustomLevels}), or null if the folder is not inside a game install.
     */
    public static Path playlistsDirFor(Path songsDir) {
        if (songsDir == null) return null;
        Path dir = songsDir.toAbsolutePath().normalize();
        Path data = dir.getParent();
        if (dir.getFileName() == null || data == null || data.getFileName() == null) return null;
        if (!dir.getFileName().toString().equalsIgnoreCase(LEVELS)) return null;
        if (!data.getFileName().toString().equalsIgnoreCase(DATA)) return null;
        Path game = data.getParent();
        return game == null ? null : game.resolve("Playlists");
    }

    /** Steam library roots listed in a libraryfolders.vdf file. */
    static List<Path> parseLibraryFolders(String vdf) {
        List<Path> libraries = new ArrayList<>();
        Matcher m = VDF_PATH.matcher(vdf);
        while (m.find()) {
            String raw = m.group(1).replaceAll("\\\\(.)", "$1"); // "D:\\SteamLibrary" → D:\SteamLibrary
            try {
                libraries.add(Path.of(raw));
            } catch (InvalidPathException ignored) {
                // a library on another OS's path syntax: skip
            }
        }
        return libraries;
    }

    private static List<Path> candidateGameDirs() {
        Set<Path> games = new LinkedHashSet<>();
        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        List<Path> steamRoots = steamRoots();
        if (os.contains("win")) {
            for (char drive = 'C'; drive <= 'Z'; drive++) {
                Path root = Path.of(drive + ":\\");
                if (!Files.isDirectory(root)) continue;
                games.add(root.resolve("Oculus Apps").resolve("Software").resolve("hyperbolic-magnetism-beat-saber"));
                games.add(root.resolve("Program Files").resolve("Oculus").resolve("Software").resolve("Software")
                        .resolve("hyperbolic-magnetism-beat-saber"));
            }
        }

        Set<Path> libraries = new LinkedHashSet<>(steamRoots);
        for (Path steam : steamRoots) {
            Path vdf = steam.resolve("steamapps").resolve("libraryfolders.vdf");
            try {
                if (Files.isRegularFile(vdf)) {
                    libraries.addAll(parseLibraryFolders(Files.readString(vdf, StandardCharsets.UTF_8)));
                }
            } catch (IOException | RuntimeException ignored) {
                // unreadable: the default locations still count
            }
        }
        for (Path library : libraries) games.add(library.resolve("steamapps").resolve("common").resolve("Beat Saber"));
        return new ArrayList<>(games);
    }

    /** Where Steam may be installed on this system. */
    private static List<Path> steamRoots() {
        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        String home = System.getProperty("user.home", "");
        List<Path> steamRoots = new ArrayList<>();
        if (os.contains("win")) {
            addIfSet(steamRoots, System.getenv("ProgramFiles(x86)"), "Steam");
            addIfSet(steamRoots, System.getenv("ProgramFiles"), "Steam");
            for (char drive = 'C'; drive <= 'Z'; drive++) {
                Path root = Path.of(drive + ":\\");
                if (!Files.isDirectory(root)) continue;
                steamRoots.add(root.resolve("SteamLibrary"));
                steamRoots.add(root.resolve("Steam"));
                steamRoots.add(root.resolve("Program Files (x86)").resolve("Steam"));
            }
        } else if (!home.isEmpty()) {
            steamRoots.add(Path.of(home, ".steam", "steam"));
            steamRoots.add(Path.of(home, ".local", "share", "Steam"));
            steamRoots.add(Path.of(home, ".var", "app", "com.valvesoftware.Steam", ".local", "share", "Steam"));
            steamRoots.add(Path.of(home, "Library", "Application Support", "Steam"));
        }
        return steamRoots;
    }

    private static void addIfSet(List<Path> into, String base, String child) {
        if (base == null || base.isBlank()) return;
        try {
            into.add(Path.of(base, child));
        } catch (InvalidPathException ignored) {
            // ignore odd environment values
        }
    }
}
