package servermultitool.core.lag;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import servermultitool.testutil.TestClock;

class InvestigationTest {
    private final TestClock clock = new TestClock();
    private final InvestigationState state = new InvestigationState();

    private long now() {
        return clock.millis();
    }

    @Test
    void runsForConfiguredSeconds() {
        assertTrue(state.start(LagTrigger.Reason.SUSTAINED, now(), 30));
        assertTrue(state.isRunning());
        clock.advance(Duration.ofSeconds(29));
        assertTrue(state.tick(now()).isEmpty());
        assertTrue(state.isRunning());
        clock.advance(Duration.ofSeconds(1));
        Optional<InvestigationState.Done> done = state.tick(now());
        assertTrue(done.isPresent());
        assertEquals(LagTrigger.Reason.SUSTAINED, done.get().reason());
        assertEquals(30, done.get().measuredSeconds());
        assertFalse(state.isRunning());
        assertTrue(state.tick(now()).isEmpty());
    }

    @Test
    void manualWhileRunningRefused() {
        assertTrue(state.start(LagTrigger.Reason.TREND, now(), 30));
        assertFalse(state.start(LagTrigger.Reason.MANUAL, now(), 30));
        assertEquals(LagTrigger.Reason.TREND, state.running().orElseThrow().reason());
    }

    @Test
    void stopMidwayDiscardsCleanly() {
        assertTrue(state.start(LagTrigger.Reason.MANUAL, now(), 30));
        clock.advance(Duration.ofSeconds(10));
        state.abort();
        assertFalse(state.isRunning());
        assertTrue(state.running().isEmpty());
        clock.advance(Duration.ofSeconds(60));
        assertTrue(state.tick(now()).isEmpty());
        assertTrue(state.start(LagTrigger.Reason.MANUAL, now(), 30));
    }

    @Test
    void cooldownAppliesAfterDone() {
        TickHealth health = new TickHealth(clock);
        LagTrigger trigger = new LagTrigger(clock);
        LagSettings settings = LagSettings.defaults();
        lag(health, 11_000);
        LagTrigger.Reason reason = trigger.check(health, settings).orElseThrow();
        trigger.started(reason);
        assertTrue(state.start(reason, now(), settings.investigationSeconds()));

        lag(health, settings.investigationSeconds() * 1000L);
        assertTrue(state.tick(now()).isPresent());
        trigger.finished();

        lag(health, 11_000);
        assertTrue(trigger.check(health, settings).isEmpty(), "still in the cooldown");
        lag(health, Duration.ofMinutes(settings.cooldownMinutes()).toMillis());
        assertEquals(Optional.of(LagTrigger.Reason.SUSTAINED), trigger.check(health, settings));
    }

    private void lag(TickHealth health, long millis) {
        for (long t = 0; t < millis; t += 100) {
            clock.advance(Duration.ofMillis(100));
            health.recordTick(100_000_000L);
        }
    }
}
