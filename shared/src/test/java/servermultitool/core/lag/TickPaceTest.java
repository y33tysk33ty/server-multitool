package servermultitool.core.lag;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import servermultitool.testutil.TestClock;

/** A server told to run at another speed than 20 TPS, or frozen or sprinting (Minecraft 1.20.3 and later). */
class TickPaceTest {
    private static final LagSettings D = LagSettings.defaults();
    private final TestClock clock = new TestClock();
    private final TickHealth health = new TickHealth(clock);
    private final LagTrigger trigger = new LagTrigger(clock);

    /** Runs {@code seconds} at that pace, with ticks of {@code tickMs} that leave the server on its chosen rate. */
    private void run(TickPace pace, int tickMs, int seconds) {
        long step = Math.round(1000 / pace.rate());
        for (long t = 0; t < seconds * 1000L; t += step) {
            clock.advance(Duration.ofMillis(step));
            health.pace(pace);
            health.recordTick(tickMs * 1_000_000L);
        }
    }

    @Test
    void limitsAtTwentyAreTheSettings() {
        assertEquals(new LagLimits(50, 3, 15, 20, 15), LagLimits.of(D, 20));
    }

    @Test
    void limitsScaleWithTheChosenRate() {
        assertEquals(new LagLimits(100, 1.5, 30, 40, 7.5), LagLimits.of(D, 10));
        assertEquals(new LagLimits(25, 6, 7.5, 10, 30), LagLimits.of(D, 40));
    }

    @Test
    void aSlowerRateOnPurposeIsNotLag() {
        run(new TickPace(10, false), 60, 40 * 60);
        assertEquals(10, health.currentTps(), 1e-9);
        assertEquals(Optional.empty(), trigger.check(health, D));
    }

    @Test
    void aFasterRateThatIsMissedIsLag() {
        run(new TickPace(40, false), 30, 30);
        assertEquals(Optional.of(LagTrigger.Reason.SUSTAINED), trigger.check(health, D));
    }

    @Test
    void changingTheRateStartsOver() {
        run(TickPace.NORMAL, 60, 60);
        assertTrue(health.sustainedOver(50, 10));
        run(new TickPace(10, false), 60, 1);
        assertEquals(List.of(), health.buckets());
        assertFalse(health.sustainedOver(50, 10));
    }

    @Test
    void pausedTimeIsLeftOut() {
        run(TickPace.NORMAL, 20, 10 * 60);
        run(new TickPace(20, true), 400, 10 * 60);
        run(TickPace.NORMAL, 20, 60);
        assertEquals(Optional.empty(), trigger.check(health, D));
        assertTrue(health.buckets().size() >= 4);
        for (TickHealth.Bucket b : health.buckets()) {
            assertEquals(20, b.tps(), 0.2); // the first one misses its first tick
            assertEquals(20, b.avgMspt(), 1e-9);
        }
    }

    @Test
    void aSlideAtAnotherRateIsMeasuredAgainstThatRate() {
        // 10 TPS chosen, sliding to 8: more than the scaled 1.5 TPS, less than the 3 TPS of the settings
        List<TickHealth.Bucket> slide = new ArrayList<>();
        long start = 0;
        for (double tps : new double[] {10, 9.6, 9.2, 8.8, 8.4, 8.0}) {
            for (int i = 0; i < 30; i++) {
                slide.add(new TickHealth.Bucket(start, (int) Math.round(tps * 10), 50, 60, 10));
                start += 10_000;
            }
        }
        assertEquals(TrendDetector.Measure.TPS, TrendDetector.detect(slide, D).orElseThrow().measure());
    }

    @Test
    void severityUsesTheScaledLimits() {
        Findings none = new Findings(List.of(), true, java.util.Set.of(), java.util.Set.of(), 0);
        assertEquals(servermultitool.core.alert.Severity.WARNING,
                SeverityRule.of(LagTrigger.Reason.SUSTAINED, 9, 110, none, D, 10));
        assertEquals(servermultitool.core.alert.Severity.CRITICAL,
                SeverityRule.of(LagTrigger.Reason.SUSTAINED, 7, 110, none, D, 10));
        assertEquals(servermultitool.core.alert.Severity.INFO,
                SeverityRule.of(LagTrigger.Reason.MANUAL, 10, 45, none, D, 10));
    }
}
