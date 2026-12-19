package servermultitool.core.lag;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;

/**
 * Decides when an investigation should start on its own. Also holds the one re-check an automatic investigation can
 * ask for when dropped items look freshly spilled ({@link FreshItemGrace}). Server thread only.
 */
public final class LagTrigger {
    public enum Reason { SUSTAINED, TREND, MANUAL }

    private final Clock clock;
    private boolean running;
    private Instant lastStart;
    private Reason recheckReason;
    private Instant recheckAt;

    public LagTrigger(Clock clock) {
        this.clock = clock;
    }

    /** The normal automatic trigger. Waits while a re-check is pending, so the re-check is the next run. */
    public Optional<Reason> check(TickHealth h, LagSettings s) {
        if (running || recheckReason != null) {
            return Optional.empty();
        }
        if (lastStart != null && clock.instant().isBefore(lastStart.plus(Duration.ofMinutes(s.cooldownMinutes())))) {
            return Optional.empty();
        }
        if (h.sustainedOver(LagLimits.of(s, h.rate()).sustainedMspt(), s.sustainedSeconds())) {
            return Optional.of(Reason.SUSTAINED);
        }
        if (TrendDetector.detect(h.buckets(), s).isPresent()) {
            return Optional.of(Reason.TREND);
        }
        return Optional.empty();
    }

    /** Asks for one re-check {@code after} from now, with the original reason; it ignores the cooldown. */
    public void scheduleRecheck(Reason reason, Duration after) {
        recheckReason = reason;
        recheckAt = clock.instant().plus(after);
    }

    /** The pending re-check once its time has come (handed out once), else empty. Never while one runs. */
    public Optional<Reason> dueRecheck() {
        if (running || recheckReason == null || clock.instant().isBefore(recheckAt)) {
            return Optional.empty();
        }
        Reason r = recheckReason;
        recheckReason = null;
        recheckAt = null;
        return Optional.of(r);
    }

    /** Drops a pending re-check (a staff check took its place). */
    public void cancelRecheck() {
        recheckReason = null;
        recheckAt = null;
    }

    public boolean recheckPending() {
        return recheckReason != null;
    }

    public void started(Reason r) {
        running = true;
        lastStart = clock.instant();
    }

    public void finished() {
        running = false;
    }

    public boolean canStartManual() {
        return !running;
    }
}
