package io.github.marhotiewer;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

class MainTest {

    @Test
    void parsesEveryOption(@TempDir Path dir) throws Exception {
        Main.Options o = Main.parseArgs(new String[]{"-d", dir.toString(), "-n", "-p", "ss-only", "--min-stars", "8,5",
                "--max-stars", "12", "-s", "camellia", "-j", "6", "--playlist", "p.bplist", "--csv", "c.csv",
                "--offline", "--no-cache"});
        assertEquals(dir.toAbsolutePath().normalize(), o.songsDir());
        assertTrue(o.dryRun());
        assertTrue(o.offline());
        assertFalse(o.useHashCache());
        assertEquals(SongFilter.Scope.SCORESABER_ONLY, o.filter().scope());
        assertEquals(8.5, o.filter().minStars());
        assertEquals(12, o.filter().maxStars());
        assertEquals("camellia", o.filter().query());
        assertEquals(6, o.parallel());
        assertTrue(o.playlist().endsWith("p.bplist"));
        assertEquals(Main.Action.RUN, o.action());
    }

    @Test
    void defaults() throws Exception {
        Main.Options o = Main.parseArgs(new String[]{"--dry-run"});
        assertNull(o.songsDir(), "auto-detected later");
        assertEquals(SongFilter.ALL, o.filter());
        assertEquals(SongBatchDownloader.DEFAULT_PARALLEL, o.parallel());
        assertTrue(o.useHashCache());
    }

    @Test
    void rejectsBadArguments(@TempDir Path dir) {
        String d = dir.toString();
        for (String[] args : new String[][]{
                {"--bogus"}, {"-d"}, {"-d", d, "-d", d}, {"-d", dir.resolve("missing").toString()},
                {"-j", "0"}, {"-j", "x"}, {"-j", "9"}, {"--min-stars", "-1"}, {"--min-stars", "abc"},
                {"--min-stars", "9", "--max-stars", "3"}, {"-p", "everything"}, {"-d", " "}}) {
            assertThrows(Main.UsageException.class, () -> Main.parseArgs(args), String.join(" ", args));
        }
    }

    @Test
    void playerOptions() throws Exception {
        Main.Options o = Main.parseArgs(new String[]{"--ss-player", "https://scoresaber.com/u/2429129807113296",
                "--bl-player", "76561198166061709", "--unplayed"});
        assertEquals("2429129807113296", o.players().get(Platform.SCORESABER));
        assertEquals("76561198166061709", o.players().get(Platform.BEATLEADER));
        assertTrue(o.unplayed());
        assertTrue(Main.parseArgs(new String[]{"-n"}).players().isEmpty());
        assertThrows(Main.UsageException.class, () -> Main.parseArgs(new String[]{"--unplayed"}), "needs a player");
        assertThrows(Main.UsageException.class, () -> Main.parseArgs(new String[]{"--ss-player", "Taichi"}), "a name is not an id");
        assertThrows(Main.UsageException.class, () -> Main.parseArgs(new String[]{"--bl-player", "76561198166061709",
                "--bl-player", "76561198166061710"}));
    }

    @Test
    void helpAndVersionWin() throws Exception {
        assertEquals(Main.Action.HELP, Main.parseArgs(new String[]{"-v", "--help"}).action());
        assertEquals(Main.Action.VERSION, Main.parseArgs(new String[]{"--version"}).action());
        assertEquals(Main.Action.DETECT, Main.parseArgs(new String[]{"--detect"}).action());
    }

    @Test
    void exitCodes() {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        Main main = new Main(new PrintStream(out), new PrintStream(err));
        assertEquals(Main.EXIT_OK, main.run(new String[]{"--help"}));
        assertTrue(out.toString().contains("--min-stars"));
        assertEquals(Main.EXIT_USAGE, main.run(new String[]{"--nope"}));
        assertTrue(err.toString().contains("Unknown option: --nope"));
        assertEquals(Main.EXIT_USAGE, main.run(new String[0]));
        assertEquals(Main.EXIT_OK, main.run(new String[]{"-v"}));
    }

    @Test
    void formatting() {
        assertEquals("999 B", Main.formatBytes(999));
        assertEquals("1.5 MB", Main.formatBytes(1024 * 1024 * 3 / 2));
        assertEquals("Ranked on ScoreSaber, 8.00–∞ ★. Made by RankedScraper.",
                Main.playlistDescription(new SongFilter("", SongFilter.Scope.SCORESABER, 8, Double.POSITIVE_INFINITY)));
        assertEquals(java.util.EnumSet.of(Platform.BEATLEADER), Main.platformsOf(SongFilter.Scope.BEATLEADER_ONLY));
    }
}
