package io.github.marhotiewer;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class RankedSongScraperTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    // Shaped like real API answers (trimmed to the fields that matter).
    private static final String SCORESABER = """
            {"data": [
              {"id": 2259007, "map": {"hash": "C355C7FFAEDB4CDFF91C77CAEA07ABDCA2662FCD", "bsid": "4ffb6",
                "songName": "Brain Power", "songSubName": "(MYUKKE. REMIX)", "songAuthorName": "NOMA",
                "levelAuthorName": "ZenithGD", "bpm": 170,
                "coverUrl": "https://cdn.scoresaber.com/covers/C355.png"},
               "difficulty": {"difficulty": 9, "gameMode": "SoloStandard", "rawDifficulty": "_ExpertPlus_SoloStandard"},
               "realm": {"stars": 12.03, "rankedAt": "2026-11-15T19:11:34.716Z"}},
              {"id": 2259006, "map": {"hash": "C355C7FFAEDB4CDFF91C77CAEA07ABDCA2662FCD", "bsid": "4ffb6",
                "songName": "Brain Power", "songSubName": "", "songAuthorName": "NOMA", "levelAuthorName": "ZenithGD", "bpm": 170},
               "difficulty": {"difficulty": 7, "gameMode": "SoloOneSaber", "rawDifficulty": "_Expert_SoloOneSaber"},
               "realm": {"stars": 10.06, "rankedAt": "2026-11-14T00:00:00Z"}}
            ],
            "metadata": {"page": 1, "itemsPerPage": 2, "totalItems": 6243, "totalPages": 3122}}
            """;

    private static final String BEATLEADER = """
            {"metadata": {"itemsPerPage": 50, "page": 1, "total": 3973},
             "data": [
              {"id": "c355x91", "song": {"id": "4ffb6xx", "hash": "c355c7ffaedb4cdff91c77caea07abdca2662fcd",
                 "name": "Brain Power", "subName": "", "author": "NOMA", "mapper": "ZenithGD", "bpm": 170, "duration": 257,
                 "coverImage": "https://eu.cdn.beatsaver.com/c355.jpg"},
               "difficulty": {"difficultyName": "ExpertPlus", "modeName": "Standard", "stars": 11.5, "rankedTime": 0}},
              {"id": "ffef91", "song": {"id": "ffef", "hash": "9102a2152ed870745006858ea037818f6a1eae81",
                 "name": "Resonation", "subName": null, "author": "kors k", "mapper": "abcbadq", "bpm": 170, "duration": 257},
               "difficulty": {"difficultyName": "Hard", "modeName": "Standard", "stars": null, "rankedTime": 1709287474}}
             ]}
            """;

    @Test
    void parsesScoreSaber() throws Exception {
        RankedSongScraper.Page page = RankedSongScraper.parseScoreSaberPage(JSON.readTree(SCORESABER), 1);
        assertEquals(3122, page.totalPages());
        assertEquals(2, page.entries().size());
        RankedSongScraper.Entry e = page.entries().getFirst();
        assertEquals("4ffb6", e.key());
        assertEquals("(MYUKKE. REMIX)", e.subName());
        RankedDifficulty d = e.difficulty();
        assertEquals(Platform.SCORESABER, d.platform());
        assertEquals("ExpertPlus", d.difficulty());
        assertEquals("Standard", d.characteristic());
        assertEquals(12.03, d.stars());
        assertEquals("2259007", d.leaderboardId());
        assertEquals(1794769894L, d.rankedAt()); // 2026-11-15T19:11:34Z
        assertEquals("OneSaber", page.entries().get(1).difficulty().characteristic());
    }

    @Test
    void parsesBeatLeader() throws Exception {
        RankedSongScraper.Page page = RankedSongScraper.parseBeatLeaderPage(JSON.readTree(BEATLEADER), 1);
        assertEquals(80, page.totalPages()); // ceil(3973 / 50)
        RankedSongScraper.Entry e = page.entries().getFirst();
        assertEquals("4ffb6", e.key(), "version suffix x is stripped");
        assertEquals(257, e.duration());
        assertEquals(0, page.entries().get(1).difficulty().stars(), "null stars read as unknown");
        assertEquals("", page.entries().get(1).subName(), "null text reads as empty");
    }

    @Test
    void mergesBothPlatformsIntoOneSong() throws Exception {
        List<RankedSongScraper.Entry> entries = new ArrayList<>();
        entries.addAll(RankedSongScraper.parseScoreSaberPage(JSON.readTree(SCORESABER), 1).entries());
        entries.addAll(RankedSongScraper.parseBeatLeaderPage(JSON.readTree(BEATLEADER), 1).entries());
        List<RankedSong> songs = RankedSongScraper.merge(entries);

        assertEquals(2, songs.size());
        RankedSong brain = songs.getFirst(); // sorted by name: Brain Power, Resonation
        assertEquals("Brain Power", brain.name());
        assertEquals("c355c7ffaedb4cdff91c77caea07abdca2662fcd", brain.hash());
        assertTrue(brain.isRankedOnBoth());
        assertEquals(3, brain.difficulties().size());
        assertEquals(12.03, brain.maxStars(Platform.SCORESABER));
        assertEquals(11.5, brain.maxStars(Platform.BEATLEADER));
        assertEquals(257, brain.duration(), "filled in from BeatLeader");
        assertEquals("https://cdn.scoresaber.com/covers/C355.png", brain.coverUrl(), "ScoreSaber's comes first");
        assertEquals(1794614400L, brain.rankedAt(), "earliest known ranked time (2026-11-14)");

        RankedSong res = songs.get(1);
        assertEquals(1709287474L, res.rankedAt());
        assertFalse(res.isRankedOn(Platform.SCORESABER));
    }

    @Test
    void mergeIgnoresDuplicatesAndBlankHashes() {
        RankedDifficulty d = new RankedDifficulty(Platform.BEATLEADER, "Standard", "Hard", 5, "1", 0);
        var a = new RankedSongScraper.Entry("ABC0000000000000000000000000000000000000", "A", "", "", "", "", "", 0, 0, d);
        var dup = new RankedSongScraper.Entry("abc0000000000000000000000000000000000000", "B", "", "", "", "", "", 0, 0, d);
        var blank = new RankedSongScraper.Entry("", "C", "", "", "", "", "", 0, 0, d);
        List<RankedSong> songs = RankedSongScraper.merge(List.of(a, dup, blank));
        assertEquals(1, songs.size());
        assertEquals("A", songs.getFirst().name());
        assertEquals(1, songs.getFirst().difficulties().size());
    }

    @Test
    void cleansKeys() {
        assertEquals("39984", RankedSongScraper.cleanKey("39984xx"));
        assertEquals("ffef", RankedSongScraper.cleanKey("FFEF"));
        assertEquals("", RankedSongScraper.cleanKey("not-a-key"));
        assertEquals("", RankedSongScraper.cleanKey(""));
    }

    @Test
    void parsesInstants() {
        assertEquals(0, RankedSongScraper.parseInstant(""));
        assertEquals(0, RankedSongScraper.parseInstant("yesterday"));
        assertEquals(0, RankedSongScraper.parseInstant(null));
        assertEquals(86400, RankedSongScraper.parseInstant("1970-01-02T00:00:00Z"));
    }

    @Test
    void emptyPagesParse() throws Exception {
        JsonNode empty = JSON.readTree("{}");
        assertTrue(RankedSongScraper.parseScoreSaberPage(empty, 1).entries().isEmpty());
        assertEquals(0, RankedSongScraper.parseBeatLeaderPage(empty, 1).totalPages());
    }
}
