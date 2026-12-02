package io.github.marhotiewer;

import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class BeatSaberLocatorTest {

    @Test
    void readsSteamLibraryFolders() {
        String vdf = """
                "libraryfolders"
                {
                	"0"
                	{
                		"path"		"/home/me/.local/share/Steam"
                		"label"		""
                	}
                	"1"
                	{
                		"path"		"/mnt/games/Steam\\\\Library"
                	}
                }
                """;
        List<Path> libs = BeatSaberLocator.parseLibraryFolders(vdf);
        assertEquals(List.of(Path.of("/home/me/.local/share/Steam"), Path.of("/mnt/games/Steam\\Library")), libs);
    }

    @Test
    void playlistsFolderSitsNextToTheGameData() {
        // an absolute base, so the expectation holds on Windows (drive letter) and elsewhere
        Path game = Path.of("games", "Beat Saber").toAbsolutePath();
        Path playlists = game.resolve("Playlists");
        assertEquals(playlists, BeatSaberLocator.playlistsDirFor(game.resolve("Beat Saber_Data").resolve("CustomLevels")));
        assertEquals(playlists, BeatSaberLocator.playlistsDirFor(game.resolve("beat saber_data").resolve("customlevels")));
        assertEquals(playlists, BeatSaberLocator.playlistsDirFor(Path.of("games", "Beat Saber", "Beat Saber_Data", "CustomLevels")),
                "a relative folder is made absolute first");
        assertNull(BeatSaberLocator.playlistsDirFor(game.resolveSibling("songs")));
        assertNull(BeatSaberLocator.playlistsDirFor(null));
    }

    @Test
    void neverFails() {
        assertNotNull(BeatSaberLocator.findSongFolders());
    }
}
