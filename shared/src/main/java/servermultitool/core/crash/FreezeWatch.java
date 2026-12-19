package servermultitool.core.crash;

import java.util.Optional;

/**
 * Freeze state machine. Not thread-safe: one watcher thread calls {@link #check} about once a second.
 * Driven by explicit nanos; never reads the clock.
 */
public final class FreezeWatch {
    private CrashSettings settings;
    private long watchdogMaxTickMillis;
    private boolean frozen;
    private boolean stillSent;
    private long lastFrozenMillis;

    public FreezeWatch(CrashSettings settings, long watchdogMaxTickMillis) {
        this.settings = settings;
        this.watchdogMaxTickMillis = watchdogMaxTickMillis;
    }

    public void updateSettings(CrashSettings settings, long watchdogMaxTickMillis) {
        this.settings = settings;
        this.watchdogMaxTickMillis = watchdogMaxTickMillis;
    }

    public Optional<FreezeEvent> check(long nowNanos, long lastTickEndNanos, boolean running) {
        if (!running) {
            reset();
            return Optional.empty();
        }
        long sinceMillis = Math.max(0L, (nowNanos - lastTickEndNanos) / 1_000_000L);
        if (sinceMillis < settings.freezeSeconds() * 1000L) {
            if (frozen) {
                long total = lastFrozenMillis;
                reset();
                return Optional.of(new FreezeEvent(FreezeEvent.Kind.RECOVERED, total));
            }
            return Optional.empty();
        }
        lastFrozenMillis = sinceMillis;
        if (!frozen) {
            frozen = true;
            return Optional.of(new FreezeEvent(FreezeEvent.Kind.FROZEN, sinceMillis));
        }
        if (!stillSent && sinceMillis >= stillFrozenMillis()) {
            stillSent = true;
            return Optional.of(new FreezeEvent(FreezeEvent.Kind.STILL_FROZEN, sinceMillis));
        }
        return Optional.empty();
    }

    private long stillFrozenMillis() {
        long t = settings.stillFrozenSeconds() * 1000L;
        return watchdogMaxTickMillis > 0 ? Math.min(t, watchdogMaxTickMillis / 2) : t;
    }

    private void reset() {
        frozen = false;
        stillSent = false;
        lastFrozenMillis = 0;
    }
}
