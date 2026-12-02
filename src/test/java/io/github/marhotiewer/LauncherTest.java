package io.github.marhotiewer;

import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * Launcher lives in src/launcher/java and is compiled for Java 8 by the Maven build only, so it is
 * reached by reflection here (an IDE that does not run that build step skips this test).
 */
class LauncherTest {

    private static int featureVersion(String spec) throws Exception {
        Class<?> launcher;
        try {
            launcher = Class.forName("io.github.marhotiewer.Launcher");
        } catch (ClassNotFoundException e) {
            assumeTrue(false, "Launcher is compiled by the Maven build");
            return 0;
        }
        Method m = launcher.getDeclaredMethod("featureVersion", String.class);
        m.setAccessible(true);
        return (int) m.invoke(null, spec);
    }

    @Test
    void readsJavaVersions() throws Exception {
        assertEquals(8, featureVersion("1.8"));
        assertEquals(11, featureVersion("11"));
        assertEquals(21, featureVersion("21"));
        assertEquals(25, featureVersion("25-ea"));
        assertEquals(0, featureVersion(""));
        assertEquals(0, featureVersion("x"));
    }
}
