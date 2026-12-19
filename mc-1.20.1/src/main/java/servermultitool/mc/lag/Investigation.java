package servermultitool.mc.lag;

import java.util.Optional;
import net.minecraft.server.MinecraftServer;
import servermultitool.core.lag.InvestigationState;
import servermultitool.core.lag.LagTrigger;
import servermultitool.core.lag.TickTimings;

/**
 * One measuring run at a time: switches the tick probe and the stack sampler on and off and adds up the tick time
 * while it runs. Server thread only.
 */
final class Investigation {
    /** What a finished run measured. */
    record Result(InvestigationState.Done done, TickTimings timings, long totalTickNanos, int ticks) {
        /** Average tick time over the run, in ms (0 when no tick was counted). */
        double avgMspt() {
            return ticks == 0 ? 0 : totalTickNanos / (double) ticks / 1_000_000.0;
        }
    }

    private final InvestigationState state = new InvestigationState();
    private TickTimings timings;
    private TickEventSampler sampler;
    private long totalTickNanos;
    private int ticks;

    /**
     * Starts measuring for {@code seconds}; false when a run is already going. {@code sampler} must be a fresh one
     * (or null when the mod index is not ready yet: the tick-event time then stays unsplit).
     */
    boolean start(LagTrigger.Reason reason, long nowMillis, int seconds, MinecraftServer server,
                  TickEventSampler sampler) {
        if (!state.start(reason, nowMillis, seconds)) {
            return false;
        }
        timings = new TickTimings();
        totalTickNanos = 0;
        ticks = 0;
        this.sampler = sampler;
        TickProbe.begin(timings);
        if (sampler != null) {
            sampler.start(server);
        }
        return true;
    }

    /** Adds one tick's time; once the time is up, stops measuring and returns what was measured. */
    Optional<Result> tick(long tickNanos, long nowMillis) {
        if (!state.isRunning()) {
            return Optional.empty();
        }
        totalTickNanos += tickNanos;
        ticks++;
        Optional<InvestigationState.Done> done = state.tick(nowMillis);
        if (done.isEmpty()) {
            return Optional.empty();
        }
        TickTimings measured = TickProbe.end();
        if (measured == null) {
            measured = timings;
        }
        TickEventSampler s = sampler;
        sampler = null;
        timings = null;
        if (s != null) {
            s.stopInto(measured);
        }
        return Optional.of(new Result(done.get(), measured, totalTickNanos, ticks));
    }

    /** Ends any run without a result: probe off, sampler thread stopped. Safe to call at any time. */
    void abort() {
        state.abort();
        TickProbe.end();
        TickEventSampler s = sampler;
        sampler = null;
        timings = null;
        if (s != null) {
            s.abort();
        }
    }

    Optional<InvestigationState.Running> running() {
        return state.running();
    }

    boolean isRunning() {
        return state.isRunning();
    }
}
