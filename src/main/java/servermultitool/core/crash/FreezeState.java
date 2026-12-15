package servermultitool.core.crash;

import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

/**
 * The freeze going on right now, shared between the freeze watcher (which fills it) and the watchdog hook (which
 * reads it). {@code historyRecorded} is true once this freeze is in the crash history. Whoever records it must first
 * win {@link #claimHistory()}, so the freeze path and the watchdog path never both count it. Lock-free: one atomic
 * reference to an immutable value.
 */
public final class FreezeState {
    public record Latest(FreezeFindings findings, boolean historyRecorded) { }

    private final AtomicReference<Latest> latest = new AtomicReference<>();

    public Optional<Latest> latest() {
        return Optional.ofNullable(latest.get());
    }

    public void set(FreezeFindings findings, boolean historyRecorded) {
        latest.set(findings == null ? null : new Latest(findings, historyRecorded));
    }

    /**
     * Atomically marks the current freeze as counted. True only for the one caller that made the change; that
     * caller records the history line. False when there is no freeze or it was already counted.
     */
    public boolean claimHistory() {
        while (true) {
            Latest l = latest.get();
            if (l == null || l.historyRecorded()) {
                return false;
            }
            if (latest.compareAndSet(l, new Latest(l.findings(), true))) {
                return true;
            }
        }
    }

    public void clear() {
        latest.set(null);
    }
}
