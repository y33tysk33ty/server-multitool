package servermultitool.core.lag;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import org.junit.jupiter.api.Test;
import servermultitool.testutil.TestClock;

class SustainedTriggerTest {
    private final TestClock clock = new TestClock();

    private void feedFor(TickHealth h, long millis, long tickMillis) {
        for (long t = 0; t < millis; t += tickMillis) {
            clock.advance(Duration.ofMillis(tickMillis));
            h.recordTick(tickMillis * 1_000_000L);
        }
    }

    @Test
    void firesAfterTenSecondsOver() {
        TickHealth h = new TickHealth(clock);
        feedFor(h, 10_200, 60); // ten full seconds plus a little of the next
        assertTrue(h.sustainedOver(50, 10));
    }

    @Test
    void firesWithTicksLongerThanOneSecond() {
        TickHealth h = new TickHealth(clock);
        feedFor(h, 12_000, 1_200);
        assertTrue(h.sustainedOver(50, 10));
    }

    @Test
    void firesWithTwoSecondTicks() {
        TickHealth h = new TickHealth(clock);
        feedFor(h, 12_000, 2_000);
        assertTrue(h.sustainedOver(50, 10));
    }

    @Test
    void notYetAfterNineSeconds() {
        TickHealth h = new TickHealth(clock);
        feedFor(h, 9_000, 60);
        assertFalse(h.sustainedOver(50, 10));
    }

    @Test
    void shortSpikeDoesNotFire() {
        TickHealth h = new TickHealth(clock);
        feedFor(h, 3_000, 200);
        feedFor(h, 7_200, 40);
        assertFalse(h.sustainedOver(50, 10));
    }

    @Test
    void currentMsptIsLastFullSecond() {
        TickHealth h = new TickHealth(clock);
        feedFor(h, 3_200, 60);
        assertTrue(Math.abs(h.currentMspt() - 60.0) < 1e-9);
    }
}
