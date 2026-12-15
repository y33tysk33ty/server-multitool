package servermultitool.core.alert;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;

public final class AlertDeduper {
    private static final int PRUNE_THRESHOLD = 1000;

    private final Clock clock;
    private final Duration cooldown;
    private final Map<String, Instant> lastAcquired = new HashMap<>();

    public AlertDeduper(Clock clock, Duration cooldown) {
        this.clock = clock;
        this.cooldown = cooldown;
    }

    public Duration cooldown() {
        return cooldown;
    }

    public synchronized boolean tryAcquire(String key) {
        Instant now = clock.instant();
        Instant last = lastAcquired.get(key);
        if (last != null && now.isBefore(last.plus(cooldown))) {
            return false;
        }
        lastAcquired.put(key, now);
        if (lastAcquired.size() > PRUNE_THRESHOLD) {
            lastAcquired.values().removeIf(t -> !now.isBefore(t.plus(cooldown)));
        }
        return true;
    }

    synchronized int size() {
        return lastAcquired.size();
    }
}
