package servermultitool.core.lag;

import java.util.Optional;

/**
 * Whether an investigation is measuring: IDLE, or RUNNING from {@code startMillis} until {@code untilMillis}.
 * Server thread only.
 */
public final class InvestigationState {
    public record Running(LagTrigger.Reason reason, long startMillis, long untilMillis) {}

    /** A finished investigation; {@code measuredSeconds} is the time it really ran, at least 1. */
    public record Done(LagTrigger.Reason reason, long startMillis, long endMillis) {
        public int measuredSeconds() {
            return (int) Math.max(1, (endMillis - startMillis) / 1000L);
        }
    }

    private Running running;

    /** Starts measuring for {@code seconds}; false (and nothing changes) when one is already running. */
    public boolean start(LagTrigger.Reason reason, long nowMillis, int seconds) {
        if (running != null) {
            return false;
        }
        running = new Running(reason, nowMillis, nowMillis + seconds * 1000L);
        return true;
    }

    /** Returns the finished investigation once its time is up, and goes back to IDLE. */
    public Optional<Done> tick(long nowMillis) {
        Running r = running;
        if (r == null || nowMillis < r.untilMillis()) {
            return Optional.empty();
        }
        running = null;
        return Optional.of(new Done(r.reason(), r.startMillis(), nowMillis));
    }

    /** Drops a running investigation without a result. */
    public void abort() {
        running = null;
    }

    public boolean isRunning() {
        return running != null;
    }

    public Optional<Running> running() {
        return Optional.ofNullable(running);
    }
}
