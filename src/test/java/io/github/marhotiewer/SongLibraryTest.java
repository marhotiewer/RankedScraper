package io.github.marhotiewer;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class SongLibraryTest {

    @Test
    void findsSongsDuplicatesAndUnreadableFolders(@TempDir Path root) throws Exception {
        Path a = BeatmapHasherTest.writeMap(root.resolve("a song"), "A");
        BeatmapHasherTest.writeMap(root.resolve("b copy"), "A"); // same content: duplicate of "a song"
        Path c = BeatmapHasherTest.writeMap(root.resolve("c other"), "C");
        Files.createDirectories(root.resolve("d broken"));
        Files.createDirectories(root.resolve(".hidden"));

        List<Integer> progress = new ArrayList<>();
        SongLibrary lib = SongLibrary.scan(root, (f, done, total) -> progress.add(done));

        assertEquals(2, lib.size());
        assertEquals(List.of(1, 2, 3, 4), progress, "hidden folders are skipped");
        String hashA = BeatmapHasher.hash(a);
        assertTrue(lib.contains(hashA.toUpperCase()));
        assertEquals(a, lib.folderOf(hashA), "first folder in name order wins");
        assertEquals(c, lib.folderOf(BeatmapHasher.hash(c)));
        assertEquals(1, lib.duplicates().size());
        assertEquals(root.resolve("b copy"), lib.duplicates().getFirst().folder());
        assertEquals(1, lib.unreadable().size());
        assertEquals(root.resolve("d broken"), lib.unreadable().getFirst().folder());
    }

    @Test
    void missingRootIsEmpty(@TempDir Path tmp) throws Exception {
        SongLibrary lib = SongLibrary.scan(tmp.resolve("nope"), null);
        assertEquals(0, lib.size());
    }

    @Test
    void hashCacheIsReusedUntilAFileChanges(@TempDir Path root, @TempDir Path data) throws Exception {
        Path map = BeatmapHasherTest.writeMap(root.resolve("map"), "A");
        String real = BeatmapHasher.hash(map);

        HashCache cache = HashCache.load(data.resolve("hashes.json"));
        // plant a fake hash for the unchanged folder: a scan must trust it (proving the cache is used)
        String fake = "f".repeat(40);
        cache.put(map, HashCache.fingerprint(map), fake);
        assertTrue(SongLibrary.scan(root, null, cache).contains(fake));

        // change a file: the fingerprint changes, so the folder is hashed again
        Files.writeString(map.resolve("Hard.dat"), "changed!");
        Files.setLastModifiedTime(map.resolve("Hard.dat"), java.nio.file.attribute.FileTime.fromMillis(1_000));
        SongLibrary lib = SongLibrary.scan(root, null, cache);
        assertFalse(lib.contains(fake));
        assertFalse(lib.contains(real), "content changed, so the level hash did too");
        assertTrue(lib.contains(BeatmapHasher.hash(map)));

        // saved and loaded again
        cache.save();
        HashCache reloaded = HashCache.load(data.resolve("hashes.json"));
        assertEquals(BeatmapHasher.hash(map), reloaded.get(map, HashCache.fingerprint(map)));
    }

    @Test
    void saveDropsFoldersThatAreGoneAndCorruptFilesLoadEmpty(@TempDir Path root, @TempDir Path data) throws Exception {
        Path map = BeatmapHasherTest.writeMap(root.resolve("map"), "A");
        HashCache cache = HashCache.load(data.resolve("h.json"));
        cache.put(map, "fp", "a".repeat(40));
        cache.put(root.resolve("gone"), "fp", "b".repeat(40));
        cache.save();
        assertEquals(1, HashCache.load(data.resolve("h.json")).size());

        Files.writeString(data.resolve("bad.json"), "{not json");
        assertEquals(0, HashCache.load(data.resolve("bad.json")).size());
    }
}
