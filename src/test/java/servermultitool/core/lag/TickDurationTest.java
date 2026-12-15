package servermultitool.core.lag;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import servermultitool.core.alert.Severity;

class TickDurationTest {
    private static final long MS = 1_000_000L;

    @Test
    void fullTickTimeWinsOnceTheHookRan() {
        // end-of-tick mod work is in the full tick but not in the game's own number
        assertEquals(60 * MS, TickDuration.pick(true, 60 * MS, 5 * MS));
    }

    @Test
    void firstTickBeforeAnyFullTickUsesTheGameNumber() {
        assertEquals(5 * MS, TickDuration.pick(true, 0, 5 * MS));
    }

    @Test
    void hookMissingFallsBackToTheGameNumber() {
        assertEquals(5 * MS, TickDuration.pick(false, 60 * MS, 5 * MS));
        assertEquals(5 * MS, TickDuration.pick(false, 0, 5 * MS));
    }

    @Test
    void endOfTickOnlyLagIsNotCalledHealthy() {
        // a staff check on a server lagging only in the end-of-tick event: 600 ticks of 60 ms full, 5 ms by the game
        long total = 0;
        for (int i = 0; i < 600; i++) {
            total += TickDuration.pick(true, 60 * MS, 5 * MS);
        }
        double avgMspt = total / 600.0 / MS;
        Findings none = new Findings(List.of(), true, Set.of(), Set.of(), 0);
        assertNotEquals(Severity.INFO,
                SeverityRule.of(LagTrigger.Reason.MANUAL, 16.0, avgMspt, none, LagSettings.defaults()));
    }
}
