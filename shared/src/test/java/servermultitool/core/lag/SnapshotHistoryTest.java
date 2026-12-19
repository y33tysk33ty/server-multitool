package servermultitool.core.lag;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import org.junit.jupiter.api.Test;

class SnapshotHistoryTest {
    static Snapshot snap(long timeMillis) {
        return new Snapshot(
                timeMillis,
                Map.of(),
                Map.of(),
                Map.of(),
                Map.of(),
                new MemoryReading(1, 2, 3, 0, OptionalLong.empty()));
    }

    @Test
    void boundedOldestDropped() {
        SnapshotHistory h = new SnapshotHistory(3);
        for (long t = 1; t <= 5; t++) {
            h.add(snap(t));
        }
        List<Snapshot> all = h.all();
        assertEquals(3, all.size());
        assertEquals(3, all.get(0).timeMillis());
        assertEquals(5, all.get(2).timeMillis());
        assertEquals(5, h.newest().orElseThrow().timeMillis());
    }

    @Test
    void emptyHistoryHasNoNewest() {
        assertTrue(new SnapshotHistory(3).newest().isEmpty());
    }

    @Test
    void oldestWithinWindow() {
        SnapshotHistory h = new SnapshotHistory(10);
        h.add(snap(0));
        h.add(snap(10 * 60_000L));
        h.add(snap(20 * 60_000L));
        h.add(snap(30 * 60_000L));
        long now = 30 * 60_000L;
        Optional<Snapshot> within = h.oldestWithin(Duration.ofMinutes(25), now);
        assertEquals(10 * 60_000L, within.orElseThrow().timeMillis());
        assertEquals(0, h.oldestWithin(Duration.ofMinutes(60), now).orElseThrow().timeMillis());
        assertTrue(h.oldestWithin(Duration.ofMinutes(25), now + 60 * 60_000L).isEmpty());
    }
}
