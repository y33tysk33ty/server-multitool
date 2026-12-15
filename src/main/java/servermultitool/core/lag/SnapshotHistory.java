package servermultitool.core.lag;

import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Optional;

/** The last N snapshots, oldest dropped first. Used from the server thread only. */
public final class SnapshotHistory {
    private final int maxSnapshots;
    private final Deque<Snapshot> items = new ArrayDeque<>();

    public SnapshotHistory(int maxSnapshots) {
        this.maxSnapshots = Math.max(1, maxSnapshots);
    }

    public void add(Snapshot s) {
        items.addLast(s);
        while (items.size() > maxSnapshots) {
            items.removeFirst();
        }
    }

    /** Oldest first. */
    public List<Snapshot> all() {
        return new ArrayList<>(items);
    }

    public Optional<Snapshot> newest() {
        return Optional.ofNullable(items.peekLast());
    }

    /** The oldest snapshot taken no earlier than {@code window} before {@code nowMillis}. */
    public Optional<Snapshot> oldestWithin(Duration window, long nowMillis) {
        long limit = nowMillis - window.toMillis();
        for (Snapshot s : items) {
            if (s.timeMillis() >= limit) {
                return Optional.of(s);
            }
        }
        return Optional.empty();
    }
}
