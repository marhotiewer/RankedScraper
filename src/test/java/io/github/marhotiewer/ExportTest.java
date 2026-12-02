package io.github.marhotiewer;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.imageio.ImageIO;
import java.io.ByteArrayInputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Base64;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

import static io.github.marhotiewer.RankedSongTest.bl;
import static io.github.marhotiewer.RankedSongTest.ss;
import static org.junit.jupiter.api.Assertions.*;

/** Playlist, CSV and ranked-list cache files. */
class ExportTest {

    private final RankedSong song = new RankedSong("ab".repeat(20), "Brain, \"Power\"", "", "NOMA", "=cmd()", "4ffb6",
            "https://x/c.png", 170.5, 257, 1_763_233_894L, Set.of(),
            List.of(ss("Expert", 10), ss("ExpertPlus", 12.03), bl("ExpertPlus", 11.5),
                    new RankedDifficulty(Platform.BEATLEADER, "OneSaber", "Hard", 6, "z", 0)));

    @Test
    void playlistListsRankedDifficultiesOnce(@TempDir Path tmp) throws Exception {
        Path file = tmp.resolve("sub/p.bplist");
        PlaylistWriter.write(file, "Ranked", "desc", List.of(song), EnumSet.allOf(Platform.class));
        JsonNode root = new ObjectMapper().readTree(file.toFile());
        assertEquals("Ranked", root.path("playlistTitle").asText());
        assertEquals("RankedScraper", root.path("playlistAuthor").asText());
        String image = root.path("image").asText();
        assertTrue(image.startsWith("data:image/png;base64,"));
        byte[] png = Base64.getDecoder().decode(image.substring(image.indexOf(',') + 1));
        assertEquals(256, ImageIO.read(new ByteArrayInputStream(png)).getWidth());

        JsonNode s = root.path("songs").get(0);
        assertEquals("AB".repeat(20), s.path("hash").asText());
        assertEquals("4ffb6", s.path("key").asText());
        assertEquals(3, s.path("difficulties").size(), "Expert+ on both platforms appears once");
        assertEquals("expertPlus", s.path("difficulties").get(1).path("name").asText());
        assertEquals("OneSaber", s.path("difficulties").get(2).path("characteristic").asText());
    }

    @Test
    void playlistOnlyListsChosenPlatforms() throws Exception {
        JsonNode root = new ObjectMapper().readTree(
                PlaylistWriter.toJson("t", "", List.of(song), EnumSet.of(Platform.BEATLEADER)));
        assertEquals(2, root.path("songs").get(0).path("difficulties").size());
    }

    @Test
    void csvEscapesAndBlocksFormulas() {
        String csv = CsvExporter.toCsv(List.of(song), s -> true);
        assertTrue(csv.startsWith("﻿hash,key,name"));
        String row = csv.split("\r\n")[1];
        assertTrue(row.contains("\"Brain, \"\"Power\"\"\""), row);
        assertTrue(row.contains("\"'=cmd()\""), "a formula is neutralised: " + row);
        assertTrue(row.contains(",12.03,11.50,"), row);
        assertTrue(row.contains(",170.50,257,2025-11-15,yes"), row);
        assertEquals("plain", CsvExporter.escape("plain"));
        assertEquals("\"a\nb\"", CsvExporter.escape("a\nb"));
    }

    @Test
    void rankedListRoundTrips(@TempDir Path tmp) throws Exception {
        Path file = tmp.resolve("list.json");
        Instant at = Instant.parse("2026-12-01T10:00:00Z");
        RankedListCache.save(file, new RankedListCache.Snapshot(at, List.of(song)));
        RankedListCache.Snapshot back = RankedListCache.load(file).orElseThrow();
        assertEquals(at, back.fetchedAt());
        assertEquals(List.of(song), back.songs());
    }

    @Test
    void damagedOrOldCacheReadsAsEmpty(@TempDir Path tmp) throws Exception {
        assertTrue(RankedListCache.load(tmp.resolve("missing.json")).isEmpty());
        Files.writeString(tmp.resolve("bad.json"), "{");
        assertTrue(RankedListCache.load(tmp.resolve("bad.json")).isEmpty());
        Files.writeString(tmp.resolve("old.json"), "{\"version\": 1, \"songs\": []}");
        assertTrue(RankedListCache.load(tmp.resolve("old.json")).isEmpty());
    }
}
