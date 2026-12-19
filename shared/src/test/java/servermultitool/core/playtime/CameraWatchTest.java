package servermultitool.core.playtime;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.UUID;
import org.junit.jupiter.api.Test;

class CameraWatchTest {
    private static final double T = 5;
    private final CameraWatch w = new CameraWatch();
    private final UUID id = UUID.randomUUID();

    @Test
    void firstSampleIsNotATurn() {
        assertFalse(w.turned(id, 90, 10, T));
    }

    @Test
    void turnAtThresholdCounts() {
        w.turned(id, 0, 0, T);
        assertTrue(w.turned(id, 5, 0, T));
        assertTrue(w.turned(id, 5, 6, T));
    }

    @Test
    void smallTurnNotCounted() {
        w.turned(id, 0, 0, T);
        assertFalse(w.turned(id, 4, 0, T));
    }

    @Test
    void smallTurnsAddUp() {
        assertFalse(w.turned(id, 0, 0, T));
        assertFalse(w.turned(id, 3, 0, T));
        assertTrue(w.turned(id, 6, 0, T));
    }

    @Test
    void yawWrapsAround() {
        w.turned(id, 179, 0, T);
        assertFalse(w.turned(id, -179, 0, T));
        UUID other = UUID.randomUUID();
        w.turned(other, 179, 0, T);
        assertTrue(w.turned(other, -170, 0, T));
    }

    @Test
    void forgetStartsFresh() {
        w.turned(id, 0, 0, T);
        w.forget(id);
        assertFalse(w.turned(id, 90, 0, T));
    }

    @Test
    void playersAreSeparate() {
        w.turned(id, 0, 0, T);
        UUID other = UUID.randomUUID();
        assertFalse(w.turned(other, 90, 0, T));
        assertFalse(w.turned(id, 2, 0, T));
    }
}
