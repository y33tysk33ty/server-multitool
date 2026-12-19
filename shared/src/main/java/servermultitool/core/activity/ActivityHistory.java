package servermultitool.core.activity;

import java.time.Clock;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Bounded, time-limited record of what players did, oldest first. */
public final class ActivityHistory {
    private final Clock clock;
    private final ArrayDeque<ActivityEntry> entries = new ArrayDeque<>();
    private Duration window;
    private int maxEntries;

    public ActivityHistory(Clock clock, Duration window, int maxEntries) {
        validate(window, maxEntries);
        this.clock = clock;
        this.window = window;
        this.maxEntries = maxEntries;
    }

    public synchronized void record(ActivityEntry e) {
        entries.addLast(e);
        trim();
    }

    public synchronized List<ActivityEntry> lastInteractionsNear(
            String dim, int x, int y, int z, int radius, int limit) {
        trim();
        List<ActivityEntry> out = new ArrayList<>();
        Iterator<ActivityEntry> it = entries.descendingIterator();
        while (it.hasNext() && out.size() < limit) {
            ActivityEntry e = it.next();
            if (e.type().isInteraction() && inCube(e, dim, x, y, z, radius)) {
                out.add(e);
            }
        }
        return out;
    }

    public synchronized List<ActivityEntry> playersNear(
            String dim, int x, int y, int z, int radius, Duration lookback) {
        trim();
        long earliest = clock.millis() - lookback.toMillis();
        Map<UUID, ActivityEntry> newestPerPlayer = new LinkedHashMap<>();
        Iterator<ActivityEntry> it = entries.descendingIterator();
        while (it.hasNext()) {
            ActivityEntry e = it.next();
            if (e.timeMillis() < earliest) {
                continue;
            }
            if (inCube(e, dim, x, y, z, radius)) {
                newestPerPlayer.putIfAbsent(e.playerId(), e);
            }
        }
        return new ArrayList<>(newestPerPlayer.values());
    }

    public synchronized List<ActivityEntry> snapshot() {
        trim();
        return new ArrayList<>(entries);
    }

    public synchronized void updateLimits(Duration window, int maxEntries) {
        validate(window, maxEntries);
        this.window = window;
        this.maxEntries = maxEntries;
        trim();
    }

    private static void validate(Duration window, int maxEntries) {
        if (maxEntries < 1) {
            throw new IllegalArgumentException("maxEntries must be at least 1");
        }
        if (window.isZero() || window.isNegative()) {
            throw new IllegalArgumentException("window must be positive");
        }
    }

    private static boolean inCube(ActivityEntry e, String dim, int x, int y, int z, int r) {
        return e.dimension().equals(dim)
                && Math.abs((long) e.x() - x) <= r
                && Math.abs((long) e.y() - y) <= r
                && Math.abs((long) e.z() - z) <= r;
    }

    private void trim() {
        while (entries.size() > maxEntries) {
            entries.pollFirst();
        }
        long oldest = clock.millis() - window.toMillis();
        while (!entries.isEmpty() && entries.peekFirst().timeMillis() < oldest) {
            entries.pollFirst();
        }
    }
}
