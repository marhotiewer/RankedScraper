package io.github.marhotiewer.gui;

import io.github.marhotiewer.Platform;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import java.util.prefs.Preferences;

import static org.junit.jupiter.api.Assertions.*;

class SettingsTest {

    @TempDir
    Path dir;
    private Preferences root;

    @BeforeEach
    void setUp() {
        root = Preferences.userRoot().node("rankedscraper-test-" + UUID.randomUUID());
    }

    @AfterEach
    void tearDown() throws Exception {
        root.removeNode();
    }

    @Test
    void savesToTheFileAndReadsItBack() {
        Path file = dir.resolve("settings.json");
        Settings s = new Settings(file, () -> root);
        assertNull(s.songsDir());
        assertEquals(Settings.Theme.DARK, s.theme());

        s.setSongsDir(dir.resolve("CustomLevels"));
        s.setTheme(Settings.Theme.LIGHT);
        s.setParallel(6);
        s.setPlayer(Platform.SCORESABER, "123", "Someone");
        assertTrue(Files.exists(file));

        Settings again = new Settings(file, () -> root);
        assertEquals(dir.resolve("CustomLevels"), again.songsDir());
        assertEquals(Settings.Theme.LIGHT, again.theme());
        assertEquals(6, again.parallel());
        assertEquals("123", again.playerId(Platform.SCORESABER));
        assertEquals("Someone", again.playerName(Platform.SCORESABER));

        again.setPlayer(Platform.SCORESABER, null, null);
        assertNull(new Settings(file, () -> root).playerId(Platform.SCORESABER));
    }

    @Test
    void movesOldSettingsOutOfPreferencesOnce() throws Exception {
        Preferences old = root.node("io/github/marhotiewer");
        old.put("songsDir", dir.resolve("Songs").toString());
        old.put("accent", "TEAL");
        old.flush();

        Path file = dir.resolve("settings.json");
        Settings s = new Settings(file, () -> root);
        assertEquals(dir.resolve("Songs"), s.songsDir());
        assertEquals(Settings.Accent.TEAL, s.accent());
        assertTrue(Files.exists(file));
        assertFalse(root.nodeExists("io"), "the old settings are removed");

        // deleting the file now resets everything
        Files.delete(file);
        assertNull(new Settings(file, () -> root).songsDir());
    }

    @Test
    void aBrokenFileFallsBackToDefaults() throws Exception {
        Path file = dir.resolve("settings.json");
        Files.writeString(file, "null");
        assertEquals(Settings.Theme.DARK, new Settings(file, () -> root).theme());
        Files.writeString(file, "{ not json");
        Settings s = new Settings(file, () -> root);
        assertEquals(Settings.Accent.VIOLET, s.accent());
        s.setAccent(Settings.Accent.PINK);
        assertEquals(Settings.Accent.PINK, new Settings(file, () -> root).accent());
    }
}
