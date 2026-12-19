package servermultitool.core.lag;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import servermultitool.testutil.TestClock;

class LagTriggerTest {
    private final TestClock clock = new TestClock();
    private final TickHealth health = new TickHealth(clock);
    private final LagTrigger trigger = new LagTrigger(clock);
    private final LagSettings settings = LagSettings.defaults();

    private void lag(long millis) {
        for (long t = 0; t < millis; t += 100) {
            clock.advance(Duration.ofMillis(100));
            health.recordTick(100_000_000L);
        }
    }

    @Test
    void firesOnSustainedLag() {
        lag(11_000);
        assertEquals(Optional.of(LagTrigger.Reason.SUSTAINED), trigger.check(health, settings));
    }

    @Test
    void healthyServerDoesNotFire() {
        for (int i = 0; i < 400; i++) {
            clock.advance(Duration.ofMillis(50));
            health.recordTick(50_000_000L);
        }
        assertTrue(trigger.check(health, settings).isEmpty());
    }

    @Test
    void cooldownBlocksRefire() {
        lag(11_000);
        trigger.started(trigger.check(health, settings).orElseThrow());
        trigger.finished();
        lag(11_000);
        assertTrue(trigger.check(health, settings).isEmpty());
        lag(Duration.ofMinutes(10).toMillis());
        assertTrue(trigger.check(health, settings).isPresent());
    }

    @Test
    void noTriggerWhileRunning() {
        lag(11_000);
        trigger.started(LagTrigger.Reason.SUSTAINED);
        lag(Duration.ofMinutes(20).toMillis());
        assertTrue(trigger.check(health, settings).isEmpty());
        assertFalse(trigger.canStartManual());
        trigger.finished();
        assertTrue(trigger.canStartManual());
    }

    /**
     * The real-server check 5 ramp: tick time climbs smoothly from 2 ms to 54 ms over about 28 minutes (about
     * 1.9 ms per minute) right after the module started. The server keeps 20 TPS until a tick takes over 50 ms, so
     * only the tick time shows the build-up. The trend warning must come well before the sustained trigger.
     */
    @Test
    void slowBuildUpWarnsByTrendWellBeforeSustained() {
        long startMillis = clock.millis();
        long lastCheck = startMillis;
        double firstTrendMinute = -1;
        double firstSustainedMinute = -1;
        while (true) {
            double minutes = (clock.millis() - startMillis) / 60_000.0;
            if (minutes > 28.5) {
                break;
            }
            double mspt = 2 + 1.9 * minutes;
            long wallMillis = Math.max(50, Math.round(mspt));
            clock.advance(Duration.ofMillis(wallMillis));
            health.recordTick(Math.round(mspt * 1_000_000));
            if (clock.millis() - lastCheck >= 1000) {
                lastCheck = clock.millis();
                Optional<LagTrigger.Reason> r = trigger.check(health, settings);
                if (r.isPresent() && r.get() == LagTrigger.Reason.TREND && firstTrendMinute < 0) {
                    firstTrendMinute = minutes;
                }
                if (health.sustainedOver(settings.sustainedMsptThreshold(), settings.sustainedSeconds())
                        && firstSustainedMinute < 0) {
                    firstSustainedMinute = minutes;
                }
            }
        }
        assertTrue(firstTrendMinute > 0, "trend never fired");
        assertTrue(firstSustainedMinute > 0, "sustained never fired");
        assertTrue(firstTrendMinute + 5 <= firstSustainedMinute,
                "trend at " + firstTrendMinute + " min, sustained at " + firstSustainedMinute + " min");
        // and the very first automatic trigger is the trend one
        TestClock c2 = new TestClock();
        TickHealth h2 = new TickHealth(c2);
        LagTrigger t2 = new LagTrigger(c2);
        long s2 = c2.millis();
        long check2 = s2;
        Optional<LagTrigger.Reason> first = Optional.empty();
        while (first.isEmpty() && c2.millis() - s2 < 29 * 60_000L) {
            double mspt = 2 + 1.9 * (c2.millis() - s2) / 60_000.0;
            c2.advance(Duration.ofMillis(Math.max(50, Math.round(mspt))));
            h2.recordTick(Math.round(mspt * 1_000_000));
            if (c2.millis() - check2 >= 1000) {
                check2 = c2.millis();
                first = t2.check(h2, settings);
            }
        }
        assertEquals(Optional.of(LagTrigger.Reason.TREND), first);
    }

    @Test
    void manualIgnoresCooldown() {
        trigger.started(LagTrigger.Reason.SUSTAINED);
        trigger.finished();
        assertTrue(trigger.canStartManual());
    }

    @Test
    void recheckComesDueAfterTheGraceAndIgnoresTheCooldownOnce() {
        lag(11_000);
        trigger.started(trigger.check(health, settings).orElseThrow());
        trigger.finished();
        trigger.scheduleRecheck(LagTrigger.Reason.SUSTAINED, Duration.ofSeconds(60));
        assertTrue(trigger.recheckPending());
        lag(59_000);
        assertTrue(trigger.dueRecheck().isEmpty());
        assertTrue(trigger.check(health, settings).isEmpty()); // still in the cooldown
        lag(1_000);
        assertEquals(Optional.of(LagTrigger.Reason.SUSTAINED), trigger.dueRecheck());
        assertFalse(trigger.recheckPending());
        assertTrue(trigger.dueRecheck().isEmpty()); // only once
        trigger.started(LagTrigger.Reason.SUSTAINED);
        trigger.finished();
        lag(11_000);
        assertTrue(trigger.check(health, settings).isEmpty()); // the cooldown counts again from the re-check
    }

    @Test
    void pendingRecheckHoldsBackTheNormalTrigger() {
        LagSettings shortCooldown = new LagSettings(50, 10, 30, 3.0, 15.0, 20.0, 30, 1, 5, 15.0, 40, 10, 5,
                java.util.List.of(), 600);
        lag(11_000);
        trigger.started(LagTrigger.Reason.SUSTAINED);
        trigger.finished();
        trigger.scheduleRecheck(LagTrigger.Reason.SUSTAINED, Duration.ofSeconds(600));
        lag(Duration.ofMinutes(2).toMillis());
        assertTrue(trigger.check(health, shortCooldown).isEmpty());
        lag(Duration.ofMinutes(8).toMillis());
        assertEquals(Optional.of(LagTrigger.Reason.SUSTAINED), trigger.dueRecheck());
    }

    @Test
    void noRecheckWhileRunning() {
        trigger.scheduleRecheck(LagTrigger.Reason.TREND, Duration.ofSeconds(1));
        trigger.started(LagTrigger.Reason.MANUAL);
        lag(2_000);
        assertTrue(trigger.dueRecheck().isEmpty());
        trigger.finished();
        assertEquals(Optional.of(LagTrigger.Reason.TREND), trigger.dueRecheck());
    }

    @Test
    void cancelledRecheckNeverComesDue() {
        trigger.scheduleRecheck(LagTrigger.Reason.SUSTAINED, Duration.ofSeconds(1));
        trigger.cancelRecheck();
        assertFalse(trigger.recheckPending());
        lag(2_000);
        assertTrue(trigger.dueRecheck().isEmpty());
    }
}
