package servermultitool.core.crash;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Optional;
import org.junit.jupiter.api.Test;

class FreezeWatchTest {
    private static final long S = 1_000_000_000L;
    private static final long TICK = 1_000 * S; // arbitrary last tick end

    private static FreezeWatch watch(long watchdogMillis) {
        return new FreezeWatch(CrashSettings.DEFAULTS, watchdogMillis);
    }

    @Test
    void noEventBelowThreshold() {
        FreezeWatch w = watch(0);
        assertTrue(w.check(TICK + 14_900_000_000L, TICK, true).isEmpty());
    }

    @Test
    void frozenAtThreshold() {
        FreezeWatch w = watch(0);
        Optional<FreezeEvent> e = w.check(TICK + 15 * S, TICK, true);
        assertEquals(FreezeEvent.Kind.FROZEN, e.orElseThrow().kind());
        assertEquals(15_000, e.get().frozenMillis());
        assertTrue(w.check(TICK + 16 * S, TICK, true).isEmpty());
    }

    @Test
    void stillFrozenOnceAtSixty() {
        FreezeWatch w = watch(0);
        w.check(TICK + 15 * S, TICK, true);
        assertTrue(w.check(TICK + 59 * S, TICK, true).isEmpty());
        FreezeEvent e = w.check(TICK + 60 * S, TICK, true).orElseThrow();
        assertEquals(FreezeEvent.Kind.STILL_FROZEN, e.kind());
        assertEquals(60_000, e.frozenMillis());
        assertTrue(w.check(TICK + 90 * S, TICK, true).isEmpty());
    }

    @Test
    void stillFrozenBeforeWatchdog() {
        FreezeWatch w = watch(60_000);
        w.check(TICK + 15 * S, TICK, true);
        assertTrue(w.check(TICK + 29 * S, TICK, true).isEmpty());
        assertEquals(FreezeEvent.Kind.STILL_FROZEN, w.check(TICK + 30 * S, TICK, true).orElseThrow().kind());
    }

    @Test
    void recoveredAfterFrozen() {
        FreezeWatch w = watch(0);
        w.check(TICK + 15 * S, TICK, true);
        w.check(TICK + 20 * S, TICK, true);
        FreezeEvent e = w.check(TICK + 21 * S, TICK + 21 * S - 1_000_000L, true).orElseThrow();
        assertEquals(FreezeEvent.Kind.RECOVERED, e.kind());
        assertEquals(20_000, e.frozenMillis());
        assertTrue(w.check(TICK + 22 * S, TICK + 21 * S, true).isEmpty());
    }

    @Test
    void noRecoveredWithoutFrozen() {
        FreezeWatch w = watch(0);
        assertTrue(w.check(TICK + 5 * S, TICK, true).isEmpty());
        assertTrue(w.check(TICK + 6 * S, TICK + 6 * S, true).isEmpty());
    }

    @Test
    void ignoredWhileStartingOrStopping() {
        FreezeWatch w = watch(0);
        assertTrue(w.check(TICK + 100 * S, TICK, false).isEmpty());
        // freeze in progress, then the server starts stopping: reset, no RECOVERED later
        w.check(TICK + 15 * S, TICK, true);
        assertTrue(w.check(TICK + 20 * S, TICK, false).isEmpty());
        assertTrue(w.check(TICK + 21 * S, TICK + 21 * S, true).isEmpty());
    }

    @Test
    void settingsReloadTakesEffect() {
        FreezeWatch w = watch(0);
        w.updateSettings(new CrashSettings(5, 10, 60, 3, 7, 90, 50.0), 0);
        assertEquals(FreezeEvent.Kind.FROZEN, w.check(TICK + 5 * S, TICK, true).orElseThrow().kind());
        assertEquals(FreezeEvent.Kind.STILL_FROZEN, w.check(TICK + 10 * S, TICK, true).orElseThrow().kind());
    }
}
