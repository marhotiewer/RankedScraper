package io.github.marhotiewer;

import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * The custom songs already present in a songs folder, indexed by their level hash.
 *
 * <p>Every direct sub-folder of the songs folder is hashed with {@link BeatmapHasher}. Folders
 * that cannot be hashed (no {@code Info.dat}, broken JSON, unreadable files, ...) are not
 * treated as installed; they are listed in {@link #unreadable()} instead. Folders whose name
 * starts with a dot are ignored (hidden folders).
 *
 * <pre>
 * SongLibrary library = SongLibrary.scan(Path.of("Beat Saber_Data/CustomLevels"), null);
 * if (!library.contains(hash)) { ... download it ... }
 * </pre>
 *
 * <p>Instances are immutable snapshots: scan again to see changes on disk. Requires Java 17+,
 * depends only on {@link BeatmapHasher}.
 */
public final class SongLibrary {

    /** A folder that could not be hashed, with the reason why. */
    public record UnreadableFolder(Path folder, String reason) { }

    /**
     * Receives progress while scanning. Callbacks run on the thread that called scan();
     * in a GUI, scan on a background thread and hop to the UI thread inside the callback.
     */
    @FunctionalInterface
    public interface ProgressListener {
        /** A folder finished hashing (successfully or not). */
        void onFolderScanned(Path folder, int scanned, int total);
    }

    private final Path root;
    private final Map<String, Path> foldersByHash;
    private final List<UnreadableFolder> unreadable;

    private SongLibrary(Path root, Map<String, Path> foldersByHash, List<UnreadableFolder> unreadable) {
        this.root = root;
        this.foldersByHash = Collections.unmodifiableMap(foldersByHash);
        this.unreadable = List.copyOf(unreadable);
    }

    /**
     * Hashes every song folder directly inside songsRoot. A missing songsRoot gives an empty library.
     *
     * @param listener optional progress listener, may be null
     * @throws IOException          if songsRoot exists but cannot be listed
     * @throws InterruptedException if the calling thread is interrupted (cancel)
     */
    public static SongLibrary scan(Path songsRoot, ProgressListener listener)
            throws IOException, InterruptedException {
        ProgressListener progress = listener != null ? listener : (f, done, total) -> { };
        Path root = songsRoot.toAbsolutePath().normalize();
        Map<String, Path> foldersByHash = new LinkedHashMap<>();
        List<UnreadableFolder> unreadable = new ArrayList<>();

        if (!Files.isDirectory(root)) {
            return new SongLibrary(root, foldersByHash, unreadable);
        }

        List<Path> folders = listSongFolders(root);
        int scanned = 0;
        for (Path folder : folders) {
            if (Thread.currentThread().isInterrupted()) throw new InterruptedException("Scan cancelled");

            try {
                foldersByHash.putIfAbsent(BeatmapHasher.hash(folder), folder); // first copy wins on duplicates
            } catch (IOException | RuntimeException e) {
                unreadable.add(new UnreadableFolder(folder, e.getMessage() != null ? e.getMessage() : e.toString()));
            }

            scanned++;
            notifyScanned(progress, folder, scanned, folders.size());
        }
        return new SongLibrary(root, foldersByHash, unreadable);
    }

    /** The scanned songs folder (absolute). */
    public Path root() {
        return root;
    }

    /** True if a song with this hash is installed. Case-insensitive; null-safe. */
    public boolean contains(String hash) {
        return hash != null && foldersByHash.containsKey(normalize(hash));
    }

    /** The folder holding the song with this hash, or null if it is not installed. */
    public Path folderOf(String hash) {
        return hash == null ? null : foldersByHash.get(normalize(hash));
    }

    /** All installed hashes (lowercase). */
    public Set<String> hashes() {
        return foldersByHash.keySet();
    }

    /** Number of distinct installed songs. */
    public int size() {
        return foldersByHash.size();
    }

    /** Folders that could not be hashed. */
    public List<UnreadableFolder> unreadable() {
        return unreadable;
    }

    // A misbehaving listener (e.g. a GUI exception) must never break the scan.
    private static void notifyScanned(ProgressListener l, Path folder, int done, int total) {
        try { l.onFolderScanned(folder, done, total); } catch (RuntimeException ignored) { }
    }

    private static List<Path> listSongFolders(Path root) throws IOException {
        List<Path> folders = new ArrayList<>();
        try (DirectoryStream<Path> entries = Files.newDirectoryStream(root)) {
            for (Path entry : entries) {
                if (Files.isDirectory(entry) && !entry.getFileName().toString().startsWith(".")) {
                    folders.add(entry);
                }
            }
        }
        folders.sort(null); // deterministic order, so duplicates always resolve the same way
        return folders;
    }

    private static String normalize(String hash) {
        return hash.trim().toLowerCase(Locale.ROOT);
    }
}
