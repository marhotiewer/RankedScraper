package io.github.marhotiewer.gui;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class AppTest {

    @Test
    void nativeLibraryIsOnlySkippedWhereJavaWouldWarn() {
        // Java 21-23 load it silently, even though they report native access as disabled
        assertFalse(App.skipNativeLibrary(21, false));
        assertFalse(App.skipNativeLibrary(23, false));
        assertTrue(App.skipNativeLibrary(24, false));
        assertTrue(App.skipNativeLibrary(27, false));
        assertFalse(App.skipNativeLibrary(21, true));
        assertFalse(App.skipNativeLibrary(27, true));
    }
}
