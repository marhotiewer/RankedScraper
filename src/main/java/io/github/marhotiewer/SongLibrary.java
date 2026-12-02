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
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorCompletionService;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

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
 * <p>Folders are hashed in parallel (one thread per CPU core, up to {@value #MAX_THREADS}); the
 * result does not depend on timing. Instances are immutable snapshots: scan again to see changes
 * on disk. Requires Java 21+, depends only on {@link BeatmapHasher}.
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

    private static final int MAX_THREADS = 8; // hashing is mostly disk reads; more threads do not help

    /** The outcome of hashing one folder: hash on success, error otherwise. */
    private record Hashed(int index, String hash, String error) { }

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
        Hashed[] results = new Hashed[folders.size()];

        int threads = Math.clamp(Runtime.getRuntime().availableProcessors(), 1, MAX_THREADS);
        ExecutorService pool = Executors.newFixedThreadPool(threads, Thread.ofPlatform().daemon().factory());
        try {
            ExecutorCompletionService<Hashed> hashing = new ExecutorCompletionService<>(pool);
            for (int i = 0; i < folders.size(); i++) {
                int index = i;
                hashing.submit(() -> hashFolder(index, folders.get(index)));
            }
            // progress is reported here, on the calling thread, as each folder finishes
            for (int scanned = 1; scanned <= folders.size(); scanned++) {
                Hashed result = take(hashing);
                results[result.index()] = result;
                notifyScanned(progress, folders.get(result.index()), scanned, folders.size());
            }
        } finally {
            pool.shutdownNow(); // on cancel: stop the remaining work
        }

        // build the index in folder order, so "first copy wins" on duplicates is deterministic
        for (Hashed result : results) {
            Path folder = folders.get(result.index());
            if (result.hash() != null) {
                foldersByHash.putIfAbsent(result.hash(), folder);
            } else {
                unreadable.add(new UnreadableFolder(folder, result.error()));
            }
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

    private static Hashed hashFolder(int index, Path folder) {
        try {
            return new Hashed(index, BeatmapHasher.hash(folder), null);
        } catch (IOException | RuntimeException | StackOverflowError e) { // one bad folder never stops the scan
            return new Hashed(index, null, e.getMessage() != null ? e.getMessage() : e.toString());
        }
    }

    private static Hashed take(ExecutorCompletionService<Hashed> hashing) throws InterruptedException {
        try {
            return hashing.take().get(); // hashFolder never throws, so this only fails on errors like OOM
        } catch (ExecutionException e) {
            throw new IllegalStateException("Hashing failed unexpectedly", e.getCause());
        }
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
