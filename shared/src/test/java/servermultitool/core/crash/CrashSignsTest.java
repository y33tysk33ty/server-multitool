package servermultitool.core.crash;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class CrashSignsTest {
    private static final CrashSettings S = CrashSettings.DEFAULTS;

    private static Optional<RollingSnapshot> snap(double mspt, long used, long max) {
        return Optional.of(new RollingSnapshot(1, 20, mspt, used, max, List.of(), Optional.empty(), 1));
    }

    @Test
    void signsMemoryNearlyFull() {
        assertTrue(CrashSigns.present(snap(10, 90, 100), false, S));
        assertFalse(CrashSigns.present(snap(10, 89, 100), false, S));
    }

    @Test
    void zeroMaxMemoryIsNoSign() {
        assertFalse(CrashSigns.present(snap(10, 5, 0), false, S));
        assertFalse(CrashSigns.present(snap(10, 5, -1), false, S));
    }

    @Test
    void signsFreezeRecorded() {
        assertTrue(CrashSigns.present(Optional.empty(), true, S));
    }

    @Test
    void signsHeavyLag() {
        assertTrue(CrashSigns.present(snap(50.0, 1, 100), false, S));
        assertFalse(CrashSigns.present(snap(49.9, 1, 100), false, S));
    }

    @Test
    void noSignsQuiet() {
        assertFalse(CrashSigns.present(snap(10, 10, 100), false, S));
        assertFalse(CrashSigns.present(Optional.empty(), false, S));
    }

    @Test
    void reasonsListsOnlyRealSigns() {
        assertEquals(List.of(CrashSigns.Reason.MEMORY_FULL), CrashSigns.reasons(snap(10, 90, 100), false, S));
        assertEquals(List.of(CrashSigns.Reason.FREEZE_RECORDED), CrashSigns.reasons(Optional.empty(), true, S));
        assertEquals(List.of(CrashSigns.Reason.HEAVY_LAG), CrashSigns.reasons(snap(60, 1, 100), false, S));
        assertEquals(List.of(CrashSigns.Reason.MEMORY_FULL, CrashSigns.Reason.FREEZE_RECORDED, CrashSigns.Reason.HEAVY_LAG),
                CrashSigns.reasons(snap(60, 95, 100), true, S));
        assertTrue(CrashSigns.reasons(snap(10, 10, 100), false, S).isEmpty());
    }
}
