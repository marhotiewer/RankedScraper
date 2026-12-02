package io.github.marhotiewer;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class RankedSongTest {

    static RankedSong song(String hash, String name, RankedDifficulty... diffs) {
        return new RankedSong(hash, name, "", "Artist", "Mapper", "1a2b", "", 120, 90, 0, Set.of(), List.of(diffs));
    }

    static RankedDifficulty ss(String diff, double stars) {
        return new RankedDifficulty(Platform.SCORESABER, "Standard", diff, stars, "1", 0);
    }

    static RankedDifficulty bl(String diff, double stars) {
        return new RankedDifficulty(Platform.BEATLEADER, "Standard", diff, stars, "x1", 0);
    }

    @Test
    void platformsComeFromDifficulties() {
        RankedSong s = song("AAAA000000000000000000000000000000000000", "N", ss("Hard", 5), bl("Expert", 7));
        assertTrue(s.isRankedOnBoth());
        assertEquals("aaaa000000000000000000000000000000000000", s.hash());
        assertEquals(7, s.maxStars());
        assertEquals(5, s.maxStars(Platform.SCORESABER));
    }

    @Test
    void difficultiesAreInGameOrder() {
        // platform, then Standard before other modes, then easiest first
        RankedSong s = song("a".repeat(40), "N", ss("ExpertPlus", 9), ss("Easy", 1),
                new RankedDifficulty(Platform.SCORESABER, "OneSaber", "Hard", 3, "", 0), bl("Normal", 2));
        assertEquals(List.of("Easy", "ExpertPlus", "Hard", "Normal"), s.difficulties().stream().map(RankedDifficulty::difficulty).toList());
        assertEquals(List.of("Easy", "Normal", "Hard", "ExpertPlus"), s.difficultyNames());
    }

    @Test
    void namesAndCommands() {
        RankedSong s = song("b".repeat(40), "", ss("Hard", 1));
        assertEquals("b".repeat(40), s.displayName());
        assertEquals("!bsr 1a2b", s.bsrCommand());
    }

    @Test
    void difficultyNames() {
        assertEquals("ExpertPlus", new RankedDifficulty(Platform.SCORESABER, null, "expertplus", 0, null, 0).difficulty());
        assertEquals("ExpertPlus", new RankedDifficulty(Platform.SCORESABER, null, "Expert+", 0, null, 0).difficulty());
        RankedDifficulty d = ss("ExpertPlus", Double.NaN);
        assertEquals(0, d.stars());
        assertEquals("Expert+", d.displayName());
        assertEquals("expertPlus", d.playlistName());
        assertEquals("Standard", new RankedDifficulty(Platform.BEATLEADER, " ", "Hard", 1, "", 0).characteristic());
        assertEquals(5, RankedDifficulty.rank("Weird"));
    }

    @Test
    void parsesPlatforms() {
        assertEquals(Platform.SCORESABER, Platform.parse(" SS "));
        assertEquals(Platform.BEATLEADER, Platform.parse("beatleader"));
        assertThrows(IllegalArgumentException.class, () -> Platform.parse("x"));
    }
}
