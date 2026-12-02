package io.github.marhotiewer;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;

import static org.junit.jupiter.api.Assertions.*;

class BeatmapHasherTest {

    static final String INFO_V2 = """
            {"_version": "2.0.0", "_songName": "Test", "_beatsPerMinute": 120, "_coverImageFilename": "cover.jpg",
             "_difficultyBeatmapSets": [{"_beatmapCharacteristicName": "Standard", "_difficultyBeatmaps": [
               {"_difficulty": "Hard", "_beatmapFilename": "Hard.dat"},
               {"_difficulty": "ExpertPlus", "_beatmapFilename": "ExpertPlus.dat"}
             ]}]}
            """;

    /** Writes a small v2 map and returns its folder. */
    static Path writeMap(Path dir, String hardContent) throws Exception {
        Files.createDirectories(dir);
        Files.writeString(dir.resolve("Info.dat"), INFO_V2);
        Files.writeString(dir.resolve("Hard.dat"), hardContent);
        Files.writeString(dir.resolve("ExpertPlus.dat"), "{\"_notes\":[1,2,3]}");
        return dir;
    }

    static String sha1(byte[]... parts) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-1");
        for (byte[] p : parts) md.update(p);
        return HexFormat.of().formatHex(md.digest());
    }

    @Test
    void hashesInfoThenDifficultiesInOrder(@TempDir Path tmp) throws Exception {
        Path map = writeMap(tmp.resolve("map"), "{\"_notes\":[]}");
        String expected = sha1(INFO_V2.getBytes(StandardCharsets.UTF_8),
                "{\"_notes\":[]}".getBytes(StandardCharsets.UTF_8),
                "{\"_notes\":[1,2,3]}".getBytes(StandardCharsets.UTF_8));
        assertEquals(expected, BeatmapHasher.hash(map));
    }

    @Test
    void ignoresByteOrderMarkAndMissingFiles(@TempDir Path tmp) throws Exception {
        Path map = tmp.resolve("map");
        Files.createDirectories(map);
        ByteArrayOutputStream bom = new ByteArrayOutputStream();
        bom.write(new byte[]{(byte) 0xEF, (byte) 0xBB, (byte) 0xBF});
        bom.write(INFO_V2.getBytes(StandardCharsets.UTF_8));
        Files.write(map.resolve("Info.dat"), bom.toByteArray());
        Files.writeString(map.resolve("hard.DAT"), "H"); // other case: still found
        String expected = sha1(INFO_V2.getBytes(StandardCharsets.UTF_8), "H".getBytes(StandardCharsets.UTF_8));
        assertEquals(expected, BeatmapHasher.hash(map));
    }

    @Test
    void failsWithoutInfo(@TempDir Path tmp) {
        assertThrows(java.io.IOException.class, () -> BeatmapHasher.hash(tmp));
    }
}
