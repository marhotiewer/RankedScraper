package io.github.marhotiewer;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class LauncherTest {

    @Test
    void readsJavaVersions() {
        assertEquals(8, Launcher.featureVersion("1.8"));
        assertEquals(11, Launcher.featureVersion("11"));
        assertEquals(21, Launcher.featureVersion("21"));
        assertEquals(25, Launcher.featureVersion("25-ea"));
        assertEquals(0, Launcher.featureVersion(""));
        assertEquals(0, Launcher.featureVersion("x"));
    }
}
