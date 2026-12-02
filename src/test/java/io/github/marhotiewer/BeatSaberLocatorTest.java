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
        Path levels = Path.of("/games/Beat Saber/Beat Saber_Data/CustomLevels");
        assertEquals(Path.of("/games/Beat Saber/Playlists"), BeatSaberLocator.playlistsDirFor(levels));
        assertEquals(Path.of("/games/Beat Saber/Playlists"),
                BeatSaberLocator.playlistsDirFor(Path.of("/games/Beat Saber/beat saber_data/customlevels")));
        assertNull(BeatSaberLocator.playlistsDirFor(Path.of("/somewhere/songs")));
        assertNull(BeatSaberLocator.playlistsDirFor(null));
    }

    @Test
    void neverFails() {
        assertNotNull(BeatSaberLocator.findSongFolders());
    }
}
