package io.github.marhotiewer;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.json.JsonMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class PlaylistTest {

    private static final JsonMapper JSON = new JsonMapper();

    @TempDir
    Path dir;

    private static RankedDifficulty diff(Platform p, String lb, String name, double stars) {
        return new RankedDifficulty(p, "Standard", name, stars, lb, 0);
    }

    private static RankedSong song(char c, String name, long rankedAt, RankedDifficulty... diffs) {
        return new RankedSong(String.valueOf(c).repeat(40), name, "", "Artist", "Mapper", c + "1", "", 0, 0, rankedAt,
                Set.of(), List.of(diffs));
    }

    private static PlayerScore score(Platform p, String lb, double acc, boolean fc) {
        return new PlayerScore(p, lb, "", "Standard", "Expert", acc, 100, 1, fc ? 0 : 3, 0, fc, "", 100);
    }

    // a: SS Hard 4★ played 97 % FC, SS Expert 6★ played 91 % not FC
    // b: SS Expert 7★ not played, BL Expert 8★ (BL not linked in most tests)
    // c: SS ExpertPlus 9★ played 88 % not FC
    private final RankedSong a = song('a', "Alpha", 300, diff(Platform.SCORESABER, "a1", "Hard", 4), diff(Platform.SCORESABER, "a2", "Expert", 6));
    private final RankedSong b = song('b', "Bravo", 200, diff(Platform.SCORESABER, "b1", "Expert", 7), diff(Platform.BEATLEADER, "b2", "Expert", 8));
    private final RankedSong c = song('c', "Charlie", 100, diff(Platform.SCORESABER, "c1", "ExpertPlus", 9));
    private final List<RankedSong> all = List.of(a, b, c);
    private final ScoreBook ssScores = new ScoreBook(EnumSet.of(Platform.SCORESABER), List.of(
            score(Platform.SCORESABER, "a1", 0.97, true),
            score(Platform.SCORESABER, "a2", 0.91, false),
            score(Platform.SCORESABER, "c1", 0.88, false)));

    private static PlaylistRecipe recipe(ScoreBook.PlayFilter play, double below, PlaylistRecipe.Order order) {
        return new PlaylistRecipe(SongFilter.Scope.ANY, 0, Double.POSITIVE_INFINITY, PlaylistRecipe.Installed.ALL,
                play, below, order, 0);
    }

    private static List<String> names(List<PlaylistRecipe.Pick> picks) {
        return picks.stream().map(p -> p.song().name()).toList();
    }

    // ---------------------------------------------------------------- recipes

    @Test
    void notFullComboKeepsOnlyThoseDifficulties() {
        List<PlaylistRecipe.Pick> picks = recipe(ScoreBook.PlayFilter.NOT_FULL_COMBO, 1, PlaylistRecipe.Order.EASIEST)
                .build(all, ssScores, s -> false);
        assertEquals(List.of("Alpha", "Charlie"), names(picks));
        assertEquals(List.of("a2"), picks.getFirst().difficulties().stream().map(RankedDifficulty::leaderboardId).toList(),
                "the full-combo Hard is not listed");
    }

    @Test
    void accuracyBelowAndOrder() {
        PlaylistRecipe r = recipe(ScoreBook.PlayFilter.ANY, 0.92, PlaylistRecipe.Order.LOWEST_ACCURACY);
        assertTrue(r.usesScores());
        assertEquals(List.of("Charlie", "Alpha"), names(r.build(all, ssScores, s -> false)));
        assertEquals(List.of(), r.build(all, ScoreBook.EMPTY, s -> false), "needs a linked account");
    }

    @Test
    void notPlayedOnlyCountsLinkedPlatforms() {
        List<PlaylistRecipe.Pick> picks = recipe(ScoreBook.PlayFilter.NOT_PLAYED, 1, PlaylistRecipe.Order.EASIEST)
                .build(all, ssScores, s -> false);
        assertEquals(List.of("Bravo"), names(picks));
        assertEquals(List.of(Platform.SCORESABER), picks.getFirst().difficulties().stream().map(RankedDifficulty::platform).toList(),
                "nothing is known about BeatLeader without an account there");
    }

    @Test
    void starRangePlatformInstalledOrderAndLimit() {
        PlaylistRecipe r = new PlaylistRecipe(SongFilter.Scope.SCORESABER, 5, 8, PlaylistRecipe.Installed.MISSING,
                ScoreBook.PlayFilter.ANY, 1, PlaylistRecipe.Order.HARDEST, 0);
        assertFalse(r.usesScores());
        // c is 9 stars, a's Hard is out of range but its Expert is in; a is installed
        assertEquals(List.of("Bravo"), names(r.build(all, ScoreBook.EMPTY, s -> s == a)));
        PlaylistRecipe newest = new PlaylistRecipe(SongFilter.Scope.ANY, 0, Double.POSITIVE_INFINITY,
                PlaylistRecipe.Installed.ALL, ScoreBook.PlayFilter.ANY, 1, PlaylistRecipe.Order.NEWEST, 2);
        assertEquals(List.of("Alpha", "Bravo"), names(newest.build(all, ScoreBook.EMPTY, s -> false)));
    }

    @Test
    void recipeSurvivesJsonAndDescribesItself() {
        PlaylistRecipe r = new PlaylistRecipe(SongFilter.Scope.BEATLEADER, 6, 9.5, PlaylistRecipe.Installed.MISSING,
                ScoreBook.PlayFilter.NOT_FULL_COMBO, 0.95, PlaylistRecipe.Order.LOWEST_ACCURACY, 25);
        assertEquals(r, PlaylistRecipe.fromJson(r.toJson()));
        assertEquals(PlaylistRecipe.ALL, PlaylistRecipe.fromJson(PlaylistRecipe.ALL.toJson()));
        assertEquals("Ranked on BeatLeader, 6 to 9.5 stars, missing only, not full combo, accuracy below 95%, at most 25 maps",
                r.describe());
        assertEquals("All ranked maps", PlaylistRecipe.ALL.describe());
        assertNull(PlaylistRecipe.fromJson(null));
        assertEquals(PlaylistRecipe.ALL, PlaylistRecipe.fromJson(JSON.createObjectNode().put("scope", "FUTURE")),
                "unknown values fall back to the defaults");
    }

    // ---------------------------------------------------------------- files

    @Test
    void writesAndReadsARecipePlaylist() throws IOException {
        PlaylistRecipe r = recipe(ScoreBook.PlayFilter.NOT_FULL_COMBO, 1, PlaylistRecipe.Order.EASIEST);
        Path file = dir.resolve("Improve.bplist");
        PlaylistWriter.write(file, "Improve", "Practice these", r.build(all, ssScores, s -> false), r);

        PlaylistFile p = PlaylistFile.read(file);
        assertEquals("Improve", p.title());
        assertEquals("RankedScraper", p.author());
        assertEquals("Practice these", p.description());
        assertEquals(r, p.recipe());
        assertNotNull(p.image());
        assertEquals(List.of(a.hash(), c.hash()), List.copyOf(p.hashes()));
        assertEquals(List.of(new PlaylistFile.Difficulty("Standard", "Expert")), p.songs().getFirst().difficulties());
        assertEquals("a1", p.songs().getFirst().key());
    }

    @Test
    void readsPlaylistsFromOtherSources() throws IOException {
        Files.createDirectories(dir.resolve("Category"));
        Files.writeString(dir.resolve("Category/beatsaver.bplist"), """
                {"playlistTitle": "BeatSaver pack", "playlistAuthor": "someone", "image": "base64,iVBORw0KGgo=",
                 "songs": [
                   {"hash": "DDDDDDDDDDDDDDDDDDDDDDDDDDDDDDDDDDDDDDDD", "songName": "D", "key": "1f",
                    "difficulties": [{"characteristic": "Standard", "name": "expertPlus"}]},
                   {"levelid": "custom_level_EEEEEEEEEEEEEEEEEEEEEEEEEEEEEEEEEEEEEEEE"},
                   {"key": "only-a-key"},
                   {"hash": "dddddddddddddddddddddddddddddddddddddddd"}
                 ],
                 "syncURL": "https://example.invalid/sync"}""", StandardCharsets.UTF_8);
        Files.writeString(dir.resolve("no-title.bplist"), "{\"songs\": []}", StandardCharsets.UTF_8);
        Files.writeString(dir.resolve("broken.bplist"), "{\"songs\": [", StandardCharsets.UTF_8);
        Files.writeString(dir.resolve("settings.json"), "{\"volume\": 3}", StandardCharsets.UTF_8);

        PlaylistFile.Scan scan = PlaylistFile.readAll(dir);
        assertEquals(List.of("BeatSaver pack", "no-title"), scan.playlists().stream().map(PlaylistFile::title).toList());
        assertEquals(1, scan.unreadable().size(), "the broken .bplist; other .json files are not playlists");
        PlaylistFile p = scan.playlists().getFirst();
        assertEquals(List.of("d".repeat(40), "e".repeat(40)), List.copyOf(p.hashes()), "no duplicates, no key-only entries");
        assertEquals("ExpertPlus", p.songs().getFirst().difficulties().getFirst().name());
        assertArrayEquals(new byte[]{(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n'}, p.image());
        assertFalse(p.hasRecipe());
        assertEquals(PlaylistFile.Scan.class, PlaylistFile.readAll(dir.resolve("missing")).getClass());
    }

    @Test
    void editingKeepsFieldsOfOtherMods() throws IOException {
        Path file = dir.resolve("mine.bplist");
        Files.writeString(file, """
                {"playlistTitle": "Old", "syncURL": "https://example.invalid/sync", "customData": {"other": 1},
                 "songs": [{"hash": "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA", "custom": true},
                           {"hash": "FFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFF"}]}""", StandardCharsets.UTF_8);

        PlaylistFile.edit(file, " New title ", "About it");
        assertEquals(1, PlaylistFile.removeSongs(file, List.of("f".repeat(40))));
        assertEquals(0, PlaylistFile.removeSongs(file, List.of("9".repeat(40))));
        assertEquals(1, PlaylistFile.addSongs(file, List.of(a, b), EnumSet.of(Platform.BEATLEADER)), "a is already in it");

        JsonNode root = JSON.readTree(file.toFile());
        assertEquals("New title", root.path("playlistTitle").asText());
        assertEquals("About it", root.path("playlistDescription").asText());
        assertEquals("https://example.invalid/sync", root.path("syncURL").asText());
        assertEquals(1, root.path("customData").path("other").asInt());
        assertTrue(root.path("songs").get(0).path("custom").asBoolean());
        assertEquals("B".repeat(40), root.path("songs").get(1).path("hash").asText());
        assertEquals("expert", root.path("songs").get(1).path("difficulties").get(0).path("name").asText(),
                "only the BeatLeader difficulty");
        assertEquals(1, root.path("songs").get(1).path("difficulties").size());
    }

    @Test
    void refusesFilesThatAreNotPlaylists() throws IOException {
        Path file = dir.resolve("x.bplist");
        Files.writeString(file, "[1, 2]", StandardCharsets.UTF_8);
        assertThrows(IOException.class, () -> PlaylistFile.read(file));
        assertThrows(IOException.class, () -> PlaylistFile.edit(file, "t", ""));
        assertEquals("[1, 2]", Files.readString(file), "left alone");
    }
}
