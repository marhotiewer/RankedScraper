package io.github.marhotiewer;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.Instant;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static io.github.marhotiewer.RankedSongTest.bl;
import static io.github.marhotiewer.RankedSongTest.ss;
import static org.junit.jupiter.api.Assertions.*;

/** PlayerApi parsing, ScoreBook matching and filters, ScoreCache, Steam accounts. */
class PlayerScoresTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    // shaped like real API answers, trimmed
    private static final String SS_SCORES = """
            {"playerScores": [
              {"score": {"rank": 13, "baseScore": 842792, "modifiedScore": 842792, "pp": 598.99, "modifiers": "",
                         "badCuts": 0, "missedNotes": 0, "fullCombo": true, "timeSet": "2026-11-09T08:33:48.718Z"},
               "leaderboard": {"id": 2249828, "songHash": "B9D3E1BF2BF7D7931A992D62EE5A0E27C82F1D8D",
                               "difficulty": {"difficulty": 9, "gameMode": "SoloStandard"}, "maxScore": 867675, "ranked": true}},
              {"score": {"rank": 50, "baseScore": 565303, "modifiedScore": 282652, "pp": 0, "modifiers": "NF",
                         "badCuts": 2, "missedNotes": 5, "fullCombo": false, "timeSet": "2026-11-01T00:00:00Z"},
               "leaderboard": {"id": 99, "songHash": "aa", "difficulty": {"difficulty": 7, "gameMode": "SoloStandard"},
                               "maxScore": 1008435, "ranked": false}}
            ],
            "metadata": {"total": 2, "page": 1, "itemsPerPage": 100}}
            """;

    private static final String BL_SCORES = """
            {"metadata": {"itemsPerPage": 100, "page": 1, "total": 1},
             "data": [{"leaderboardId": "51930xxx91", "accuracy": 0.97132224, "pp": 552.5, "rank": 13, "modifiers": "FS",
                       "badCuts": 1, "missedNotes": 3, "fullCombo": false, "timeset": "1794213227",
                       "leaderboard": {"song": {"hash": "b9d3e1bf2bf7d7931a992d62ee5a0e27c82f1d8d"},
                                       "difficulty": {"difficultyName": "ExpertPlus", "modeName": "Standard"}}}]}
            """;

    @Test
    void parsesScoreSaberScoresAndSkipsUnranked() throws Exception {
        List<PlayerScore> scores = PlayerApi.parseScoreSaberScores(JSON.readTree(SS_SCORES));
        assertEquals(1, scores.size());
        PlayerScore s = scores.getFirst();
        assertEquals("2249828", s.leaderboardId());
        assertEquals("b9d3e1bf2bf7d7931a992d62ee5a0e27c82f1d8d", s.hash());
        assertEquals("ExpertPlus", s.difficulty());
        assertEquals("Standard", s.characteristic());
        assertEquals(842792.0 / 867675, s.accuracy(), 1e-12, "base score / max score, as ScoreSaber shows it");
        assertTrue(s.fullCombo());
        assertEquals(1794213228L, s.timeSet());
    }

    @Test
    void parsesBeatLeaderScores() throws Exception {
        PlayerScore s = PlayerApi.parseBeatLeaderScores(JSON.readTree(BL_SCORES)).getFirst();
        assertEquals("51930xxx91", s.leaderboardId());
        assertEquals(0.97132224, s.accuracy(), 1e-9);
        assertEquals(3, s.missedNotes());
        assertEquals("FS", s.modifiers());
        assertEquals(1794213227L, s.timeSet());
    }

    @Test
    void parsesProfiles() throws Exception {
        PlayerProfile ss = PlayerApi.parseScoreSaberProfile(JSON.readTree("""
                {"id": "2429129807113296", "name": "Taichidesu", "profilePicture": "https://x/a.png", "country": "JP",
                 "pp": 17487.04, "rank": 45, "countryRank": 2,
                 "scoreStats": {"averageRankedAccuracy": 95.79266991289597, "rankedPlayCount": 1016}}"""));
        assertEquals(0.9579266991289597, ss.averageRankedAccuracy(), 1e-12, "ScoreSaber gives a percentage");
        assertEquals("https://scoresaber.com/u/2429129807113296", ss.profileUrl());
        PlayerProfile bl = PlayerApi.parseBeatLeaderProfile(JSON.readTree("""
                {"id": "76561198166061709", "name": "Taichidesu", "avatar": "", "country": "JP", "pp": 19555.83,
                 "rank": 22, "countryRank": 1, "scoreStats": {"averageRankedAccuracy": 0.9697333, "rankedPlayCount": 200}}"""));
        assertEquals(0.9697333, bl.averageRankedAccuracy(), 1e-9);
        assertEquals(200, bl.rankedPlayCount());
        assertEquals("x", new PlayerProfile(Platform.BEATLEADER, "x", " ", null, null, 0, 0, 0, 0, 0).name(), "blank name: the id");
    }

    @Test
    void extractsIdsFromLinksAndNumbers() {
        assertEquals(Optional.of("2429129807113296"), PlayerApi.extractId("https://scoresaber.com/u/2429129807113296?page=2"));
        assertEquals(Optional.of("76561198166061709"), PlayerApi.extractId("beatleader.xyz/u/76561198166061709"));
        assertEquals(Optional.of("76561198166061709"), PlayerApi.extractId("https://www.beatleader.com/u/76561198166061709"));
        assertEquals(Optional.of("76561198166061709"), PlayerApi.extractId(" 76561198166061709 "));
        assertEquals(Optional.empty(), PlayerApi.extractId("Taichidesu"));
        assertEquals(Optional.empty(), PlayerApi.extractId("123"), "too short to be an id: searched as a name");
    }

    // ---------------------------------------------------------------- ScoreBook

    private static PlayerScore score(Platform p, String lb, String hash, String diff, double acc, double pp, boolean fc) {
        return new PlayerScore(p, lb, hash, "Standard", diff, acc, pp, 1, fc ? 0 : 2, 0, fc, "", 100);
    }

    private final RankedSong song = new RankedSong("a".repeat(40), "Song", "", "", "", "", "", 0, 0, 0, Set.of(),
            List.of(ss("Hard", 5), ss("ExpertPlus", 10), bl("ExpertPlus", 11)));
    private final RankedSong other = new RankedSong("b".repeat(40), "Other", "", "", "", "", "", 0, 0, 0, Set.of(),
            List.of(ss("Expert", 7)));

    @Test
    void matchesByLeaderboardIdOrByChart() {
        // RankedSongTest.ss() uses leaderboard id "1" and bl() "x1"
        PlayerScore byId = score(Platform.SCORESABER, "1", "", "Hard", 0.95, 300, true);
        PlayerScore byChart = score(Platform.BEATLEADER, "different", "a".repeat(40), "ExpertPlus", 0.9, 400, false);
        ScoreBook book = new ScoreBook(EnumSet.allOf(Platform.class), List.of(byId, byChart));
        assertSame(byChart, book.score(song, song.difficulties().get(2)));
        ScoreBook.SongStats s = book.stats(song);
        assertTrue(s.isPlayed());
        assertEquals(3, s.ranked());
        assertEquals(0.9, s.lowestAcc(), 1e-12);
        assertEquals(400, s.bestPp().pp());
        assertEquals(1, s.notFullCombo());
        assertEquals(0.95, s.best().accuracy(), 1e-12);
    }

    @Test
    void filters() {
        PlayerScore fc = score(Platform.SCORESABER, "1", "", "Hard", 0.95, 300, true);
        ScoreBook book = new ScoreBook(EnumSet.of(Platform.SCORESABER), List.of(fc));
        // ss() gives every ScoreSaber difficulty id "1", so "song" counts as played on each of its two SS difficulties
        assertTrue(book.matches(song, ScoreBook.PlayFilter.PLAYED, 1));
        assertFalse(book.matches(song, ScoreBook.PlayFilter.NOT_PLAYED, 1));
        assertFalse(book.matches(song, ScoreBook.PlayFilter.NOT_FULL_COMBO, 1));
        assertTrue(book.matches(song, ScoreBook.PlayFilter.ANY, 0.96), "played below 96%");
        assertFalse(book.matches(song, ScoreBook.PlayFilter.ANY, 0.90));

        ScoreBook none = new ScoreBook(EnumSet.of(Platform.SCORESABER), List.of());
        assertTrue(none.matches(other, ScoreBook.PlayFilter.NOT_PLAYED, 1));
        assertFalse(none.matches(other, ScoreBook.PlayFilter.ANY, 0.9), "never played: no accuracy to be below");
        assertTrue(ScoreBook.EMPTY.matches(other, ScoreBook.PlayFilter.PLAYED, 0.5), "no account: everything passes");
    }

    @Test
    void scoresOfUnlinkedPlatformsAreIgnored() {
        PlayerScore blScore = score(Platform.BEATLEADER, "x1", "a".repeat(40), "ExpertPlus", 0.9, 1, true);
        ScoreBook book = new ScoreBook(EnumSet.of(Platform.SCORESABER), List.of(blScore));
        assertFalse(book.stats(song).isPlayed());
        assertEquals(2, book.stats(song).ranked(), "only the linked platform's difficulties count");
        assertEquals(0, book.size());
    }

    @Test
    void unplayedDifficulties() {
        PlayerScore blOnly = score(Platform.BEATLEADER, "x1", "a".repeat(40), "ExpertPlus", 0.9, 1, true);
        ScoreBook book = new ScoreBook(EnumSet.allOf(Platform.class), List.of(blOnly));
        assertTrue(book.matches(song, ScoreBook.PlayFilter.UNPLAYED_DIFFICULTIES, 1));
    }

    // ---------------------------------------------------------------- cache and Steam

    @Test
    void cacheRoundTrips(@TempDir Path tmp) throws Exception {
        PlayerProfile p = new PlayerProfile(Platform.SCORESABER, "1", "Me", "u", "NL", 123.4, 5, 6, 0.95, 7);
        var entries = Map.of(Platform.SCORESABER, new ScoreCache.Entry(p, Instant.parse("2026-12-01T00:00:00Z"),
                List.of(score(Platform.SCORESABER, "1", "a".repeat(40), "Hard", 0.95, 300, true))));
        ScoreCache.save(tmp.resolve("s.json"), entries);
        assertEquals(entries, ScoreCache.load(tmp.resolve("s.json")));
        assertTrue(ScoreCache.load(tmp.resolve("missing.json")).isEmpty());
    }

    @Test
    void readsSteamLoginUsers() {
        String vdf = """
                "users"
                {
                	"76561198000000001"
                	{
                		"AccountName"		"me"
                		"PersonaName"		"My \\"Name\\""
                		"MostRecent"		"0"
                	}
                	"76561198000000002"
                	{
                		"PersonaName"		"Other"
                		"MostRecent"		"1"
                	}
                }
                """;
        var accounts = BeatSaberLocator.parseLoginUsers(vdf);
        assertEquals(2, accounts.size());
        assertEquals(new BeatSaberLocator.SteamAccount("76561198000000001", "My \"Name\"", false), accounts.getFirst());
        assertTrue(accounts.get(1).mostRecent());
        assertNotNull(BeatSaberLocator.steamAccounts());
    }
}
