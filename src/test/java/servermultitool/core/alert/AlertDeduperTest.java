package servermultitool.core.alert;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import org.junit.jupiter.api.Test;
import servermultitool.testutil.TestClock;

class AlertDeduperTest {
    @Test
    void unseenKeyAcquiresThenBlocksUntilCooldown() {
        TestClock clock = new TestClock();
        AlertDeduper d = new AlertDeduper(clock, Duration.ofSeconds(300));
        assertTrue(d.tryAcquire("a"));
        clock.advance(Duration.ofSeconds(299));
        assertFalse(d.tryAcquire("a"));
        assertTrue(d.tryAcquire("b"));
        clock.advance(Duration.ofSeconds(1));
        assertTrue(d.tryAcquire("a"));
    }

    @Test
    void prunesExpiredKeysPastThousandEntries() {
        TestClock clock = new TestClock();
        AlertDeduper d = new AlertDeduper(clock, Duration.ofSeconds(10));
        for (int i = 0; i < 1001; i++) {
            d.tryAcquire("k" + i);
        }
        clock.advance(Duration.ofSeconds(11));
        assertTrue(d.tryAcquire("new"));
        assertTrue(d.size() <= 2);
    }
}
