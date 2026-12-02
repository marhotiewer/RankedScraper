package io.github.marhotiewer.gui;

import io.github.marhotiewer.Platform;
import io.github.marhotiewer.PlayerProfile;
import io.github.marhotiewer.PlayerScore;
import io.github.marhotiewer.RankedDifficulty;
import io.github.marhotiewer.RankedSong;
import io.github.marhotiewer.ScoreCache;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class AppStateTest {

    private static RankedSong song(RankedDifficulty... diffs) {
        return new RankedSong("a".repeat(40), "Song", "", "", "", "", "", 0, 0, 0, Set.of(), List.of(diffs));
    }

    private static RankedDifficulty ss(String diff, String leaderboard) {
        return new RankedDifficulty(Platform.SCORESABER, "Standard", diff, 5, leaderboard, 0);
    }

    @Test
    void scoreSummariesFollowANewRankedList() {
        AppState state = new AppState();
        PlayerScore played = new PlayerScore(Platform.SCORESABER, "1", "a".repeat(40), "Standard", "Hard",
                0.95, 300, 1, 0, 0, true, "", 0);
        PlayerProfile me = new PlayerProfile(Platform.SCORESABER, "me", "Me", "", "", 0, 0, 0, 0, 0);
        state.setSongs(List.of(song(ss("Hard", "1"))), Instant.now());
        state.setScores(Map.of(Platform.SCORESABER, new ScoreCache.Entry(me, Instant.now(), List.of(played))),
                EnumSet.of(Platform.SCORESABER));
        RankedSong before = state.songs().getFirst();
        assertEquals(1, state.scores().stats(before).ranked());

        // a sync ranks a second difficulty of the same map: the summary must count it
        state.setSongs(List.of(song(ss("Hard", "1"), ss("Expert", "2"))), Instant.now());
        RankedSong after = state.songs().getFirst();
        assertEquals(2, state.scores().stats(after).ranked());
        assertEquals(1, state.scores().stats(after).played());
    }

    @Test
    void unlinkedPlatformsAreIgnored() {
        AppState state = new AppState();
        PlayerProfile me = new PlayerProfile(Platform.BEATLEADER, "me", "Me", "", "", 0, 0, 0, 0, 0);
        state.setScores(Map.of(Platform.BEATLEADER, new ScoreCache.Entry(me, Instant.now(), List.of())), Set.of());
        assertFalse(state.hasAccounts());
        assertNull(state.profile(Platform.BEATLEADER));
    }

    @Test
    void cancelledDownloadsAreMissingAgain() {
        AppState state = new AppState();
        RankedSong s = song(ss("Hard", "1"));
        state.setSongs(List.of(s), Instant.now());
        state.beginBatch(List.of(s), new io.github.marhotiewer.TransferMonitor());
        state.markDownloading(s.hash());
        assertEquals(AppState.Status.DOWNLOADING, state.status(s));
        state.endBatch();
        assertEquals(AppState.Status.MISSING, state.status(s));
        assertNull(state.batch());
    }
}
