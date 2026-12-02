package io.github.marhotiewer;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static io.github.marhotiewer.RankedSongTest.bl;
import static io.github.marhotiewer.RankedSongTest.ss;
import static org.junit.jupiter.api.Assertions.*;

class SongFilterTest {

    private final RankedSong both = new RankedSong("a".repeat(40), "Brain Power", "(Remix)", "NOMA", "ZenithGD", "4ffb6", "",
            170, 0, 0, Set.of(), List.of(ss("Hard", 4), ss("ExpertPlus", 12), bl("Expert", 9)));
    private final RankedSong ssOnly = new RankedSong("b".repeat(40), "Ghost", "", "Camellia", "Joetastic", "", "",
            0, 0, 0, Set.of(), List.of(ss("Expert", 7)));
    private final RankedSong blOnly = new RankedSong("c".repeat(40), "Other", "", "X", "Y", "", "",
            0, 0, 0, Set.of(), List.of(bl("Normal", 0)));

    @Test
    void allMatchesEverything() {
        assertTrue(SongFilter.ALL.test(both));
        assertTrue(SongFilter.ALL.test(blOnly));
        assertFalse(SongFilter.ALL.hasStarRange());
    }

    @Test
    void scopes() {
        SongFilter f = SongFilter.ALL;
        assertTrue(f.withScope(SongFilter.Scope.BOTH).test(both));
        assertFalse(f.withScope(SongFilter.Scope.BOTH).test(ssOnly));
        assertTrue(f.withScope(SongFilter.Scope.SCORESABER).test(both));
        assertFalse(f.withScope(SongFilter.Scope.SCORESABER_ONLY).test(both));
        assertTrue(f.withScope(SongFilter.Scope.SCORESABER_ONLY).test(ssOnly));
        assertTrue(f.withScope(SongFilter.Scope.BEATLEADER_ONLY).test(blOnly));
        assertFalse(f.withScope(SongFilter.Scope.BEATLEADER).test(ssOnly));
    }

    @Test
    void starsUseAnyDifficultyOfTheChosenPlatforms() {
        assertTrue(SongFilter.ALL.withStars(10, 13).test(both));      // SS Expert+ 12
        assertTrue(SongFilter.ALL.withStars(8.5, 9.5).test(both));    // BL Expert 9
        assertFalse(SongFilter.ALL.withStars(5, 6).test(both));
        SongFilter blOnlyStars = new SongFilter("", SongFilter.Scope.BEATLEADER, 10, 13);
        assertFalse(blOnlyStars.test(both), "only BeatLeader's 9 stars count");
        assertTrue(SongFilter.ALL.withStars(0, 1).test(blOnly), "unknown stars match from 0");
        assertFalse(SongFilter.ALL.withStars(0.5, 1).test(blOnly));
    }

    @Test
    void reversedRangeIsSwappedAndBadValuesIgnored() {
        SongFilter f = SongFilter.ALL.withStars(13, 10);
        assertEquals(10, f.minStars());
        assertEquals(13, f.maxStars());
        SongFilter g = SongFilter.ALL.withStars(Double.NaN, -1);
        assertFalse(g.hasStarRange());
    }

    @Test
    void queryMatchesAllWordsAnywhere() {
        assertTrue(SongFilter.ALL.withQuery("brain noma").test(both));
        assertTrue(SongFilter.ALL.withQuery("ZENITH").test(both));
        assertTrue(SongFilter.ALL.withQuery("4ffb6").test(both));
        assertTrue(SongFilter.ALL.withQuery("remix").test(both));
        assertFalse(SongFilter.ALL.withQuery("brain camellia").test(both));
        assertTrue(SongFilter.ALL.withQuery("   ").test(ssOnly));
    }
}
