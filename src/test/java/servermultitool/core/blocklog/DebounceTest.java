package servermultitool.core.blocklog;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.UUID;
import org.junit.jupiter.api.Test;

class DebounceTest {
    private static final UUID STEVE = UUID.fromString("11111111-2222-3333-4444-555555555555");
    private static final UUID ALEX = UUID.fromString("22222222-2222-3333-4444-555555555555");

    @Test
    void firstCallPassesRepeatsWithinTheGapDoNot() {
        Debounce d = new Debounce(500);
        assertTrue(d.allow(STEVE, 10_000));
        assertFalse(d.allow(STEVE, 10_001));
        assertFalse(d.allow(STEVE, 10_499));
        assertTrue(d.allow(STEVE, 10_500));
    }

    @Test
    void blockedCallsDoNotPushTheWindowOut() {
        Debounce d = new Debounce(500);
        assertTrue(d.allow(STEVE, 0));
        assertFalse(d.allow(STEVE, 400));
        assertTrue(d.allow(STEVE, 500));
    }

    @Test
    void playersAreIndependent() {
        Debounce d = new Debounce(500);
        assertTrue(d.allow(STEVE, 0));
        assertTrue(d.allow(ALEX, 1));
    }

    @Test
    void forgetAndClearResetThePlayer() {
        Debounce d = new Debounce(500);
        assertTrue(d.allow(STEVE, 0));
        d.forget(STEVE);
        assertTrue(d.allow(STEVE, 1));
        d.clear();
        assertTrue(d.allow(STEVE, 2));
    }
}
