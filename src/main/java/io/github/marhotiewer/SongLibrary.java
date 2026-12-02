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
 * <p>Pass a {@link HashCache} to skip folders that have not changed since the last scan.
 * Folders that hold a song already found in an earlier folder are listed in {@link #duplicates()}.
 *
 * <p>Folders are hashed in parallel (one thread per CPU core, up to {@value #MAX_THREADS}); the
 * result does not depend on timing. Instances are immutable snapshots: scan again to see changes
 * on disk. Requires Java 21+, depends on {@link BeatmapHasher} and {@link HashCache}.
 */
public final class SongLibrary {

    /** A folder that could not be hashed, with the reason why. */
    public record UnreadableFolder(Path folder, String reason) { }

    /** A folder holding the same song as an earlier folder (in name order). */
    public record DuplicateFolder(Path folder, String hash, Path original) { }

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
    private final List<DuplicateFolder> duplicates;

    private SongLibrary(Path root, Map<String, Path> foldersByHash, List<UnreadableFolder> unreadable,
                        List<DuplicateFolder> duplicates) {
        this.root = root;
        this.foldersByHash = Collections.unmodifiableMap(foldersByHash);
        this.unreadable = List.copyOf(unreadable);
        this.duplicates = List.copyOf(duplicates);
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
        return scan(songsRoot, listener, null);
    }

    /**
     * Like {@link #scan(Path, ProgressListener)}, reusing and updating cached hashes.
     *
     * @param cache optional, may be null; the caller saves it afterwards if wanted
     */
    public static SongLibrary scan(Path songsRoot, ProgressListener listener, HashCache cache)
            throws IOException, InterruptedException {
        ProgressListener progress = listener != null ? listener : (f, done, total) -> { };
        Path root = songsRoot.toAbsolutePath().normalize();
        Map<String, Path> foldersByHash = new LinkedHashMap<>();
        List<UnreadableFolder> unreadable = new ArrayList<>();
        List<DuplicateFolder> duplicates = new ArrayList<>();

        if (!Files.isDirectory(root)) {
            return new SongLibrary(root, foldersByHash, unreadable, duplicates);
        }

        List<Path> folders = listSongFolders(root);
        Hashed[] results = new Hashed[folders.size()];

        int threads = Math.clamp(Runtime.getRuntime().availableProcessors(), 1, MAX_THREADS);
        ExecutorService pool = Executors.newFixedThreadPool(threads, Thread.ofPlatform().daemon().factory());
        try {
            ExecutorCompletionService<Hashed> hashing = new ExecutorCompletionService<>(pool);
            for (int i = 0; i < folders.size(); i++) {
                int index = i;
                hashing.submit(() -> hashFolder(index, folders.get(index), cache));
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
            if (result.hash() == null) {
                unreadable.add(new UnreadableFolder(folder, result.error()));
            } else {
                Path original = foldersByHash.putIfAbsent(result.hash(), folder);
                if (original != null) duplicates.add(new DuplicateFolder(folder, result.hash(), original));
            }
        }
        return new SongLibrary(root, foldersByHash, unreadable, duplicates);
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

    /** Extra copies of songs that are already installed in another folder. */
    public List<DuplicateFolder> duplicates() {
        return duplicates;
    }

    /** Every installed song: hash (lowercase) → its folder. */
    public Map<String, Path> foldersByHash() {
        return foldersByHash;
    }

    private static Hashed hashFolder(int index, Path folder, HashCache cache) {
        try {
            String fingerprint = null;
            if (cache != null) {
                try {
                    fingerprint = HashCache.fingerprint(folder);
                    String cached = cache.get(folder, fingerprint);
                    if (cached != null) return new Hashed(index, cached, null);
                } catch (IOException e) {
                    fingerprint = null; // hash it the normal way; it reports any real problem
                }
            }
            String hash = BeatmapHasher.hash(folder);
            if (cache != null && fingerprint != null) cache.put(folder, fingerprint, hash);
            return new Hashed(index, hash, null);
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
