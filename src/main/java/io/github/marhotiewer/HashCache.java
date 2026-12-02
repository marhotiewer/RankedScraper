package io.github.marhotiewer;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Stream;

/**
 * Remembers the level hash of each song folder, so a rescan only hashes folders that changed.
 *
 * <p>A folder's entry is reused only while its fingerprint is unchanged: the name, size and
 * modification time of every file in it (sub-folders included). Editing, adding, removing or
 * renaming any file therefore hashes the folder again. Thread-safe.
 *
 * <pre>
 * HashCache cache = HashCache.load(Path.of("hashes.json"));
 * SongLibrary library = SongLibrary.scan(songsDir, null, cache);
 * cache.save();
 * </pre>
 *
 * <p>Requires Jackson. A missing or corrupt cache file simply starts empty.
 */
public final class HashCache {

    private static final int VERSION = 1;
    private static final int MAX_DEPTH = 4; // maps keep their files at the top level; a little slack

    private record Entry(String fingerprint, String hash) { }

    private static final JsonMapper JSON = new JsonMapper();

    private final Path file;
    private final Map<String, Entry> entries = new ConcurrentHashMap<>();

    private HashCache(Path file) {
        this.file = file;
    }

    /** A cache that is never saved. */
    public static HashCache inMemory() {
        return new HashCache(null);
    }

    /** Loads the cache from the file; starts empty if it is missing or unreadable. */
    public static HashCache load(Path file) {
        HashCache cache = new HashCache(file);
        try {
            if (file != null && Files.isRegularFile(file)) {
                JsonNode root = JSON.readTree(file.toFile());
                if (root.path("version").asInt() == VERSION) {
                    root.path("folders").properties().forEach(e -> {
                        String fp = e.getValue().path("fingerprint").asText("");
                        String hash = e.getValue().path("hash").asText("");
                        if (!fp.isEmpty() && hash.matches("[0-9a-f]{40}")) cache.entries.put(e.getKey(), new Entry(fp, hash));
                    });
                }
            }
        } catch (IOException | RuntimeException e) {
            cache.entries.clear(); // corrupt: start over, the hashes are recomputed
        }
        return cache;
    }

    /** The cached hash if the folder is unchanged, else null. */
    public String get(Path folder, String fingerprint) {
        Entry e = entries.get(key(folder));
        return e != null && e.fingerprint().equals(fingerprint) ? e.hash() : null;
    }

    public void put(Path folder, String fingerprint, String hash) {
        entries.put(key(folder), new Entry(fingerprint, hash));
    }

    public int size() {
        return entries.size();
    }

    /** Forgets every folder. */
    public void clear() {
        entries.clear();
    }

    /**
     * Writes the cache file (atomically where possible), dropping folders that no longer exist.
     * Does nothing for an in-memory cache.
     */
    public void save() throws IOException {
        if (file == null) return;
        entries.keySet().removeIf(k -> !Files.isDirectory(Path.of(k)));
        ObjectNode root = JSON.createObjectNode();
        root.put("version", VERSION);
        ObjectNode folders = root.putObject("folders");
        entries.entrySet().stream().sorted(Map.Entry.comparingByKey()).forEach(e -> {
            ObjectNode o = folders.putObject(e.getKey());
            o.put("fingerprint", e.getValue().fingerprint());
            o.put("hash", e.getValue().hash());
        });
        writeAtomically(file, JSON.writeValueAsBytes(root));
    }

    /**
     * A short digest of every file's relative path, size and modification time.
     *
     * @throws IOException if the folder cannot be listed
     */
    public static String fingerprint(Path folder) throws IOException {
        List<String> lines = new ArrayList<>();
        try (Stream<Path> walk = Files.walk(folder, MAX_DEPTH)) {
            for (Path p : (Iterable<Path>) walk::iterator) {
                BasicFileAttributes a = Files.readAttributes(p, BasicFileAttributes.class);
                if (!a.isRegularFile()) continue;
                lines.add(folder.relativize(p).toString().replace('\\', '/') + "|" + a.size() + "|"
                        + a.lastModifiedTime().toMillis());
            }
        }
        lines.sort(null);
        MessageDigest md = sha1();
        for (String line : lines) {
            md.update(line.getBytes(StandardCharsets.UTF_8));
            md.update((byte) '\n');
        }
        return HexFormat.of().formatHex(md.digest());
    }

    private static String key(Path folder) {
        return folder.toAbsolutePath().normalize().toString();
    }

    private static MessageDigest sha1() {
        try {
            return MessageDigest.getInstance("SHA-1");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Writes to a temp file next to the target, then moves it into place. */
    static void writeAtomically(Path target, byte[] content) throws IOException {
        Path dir = target.toAbsolutePath().getParent();
        Files.createDirectories(dir);
        Path tmp = Files.createTempFile(dir, target.getFileName().toString(), ".tmp");
        try {
            Files.write(tmp, content);
            try {
                Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (IOException e) {
                Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(tmp);
        }
    }
}
