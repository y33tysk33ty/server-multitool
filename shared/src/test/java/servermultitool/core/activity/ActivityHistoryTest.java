package servermultitool.core.activity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import servermultitool.testutil.TestClock;

class ActivityHistoryTest {
    private static final String OW = "minecraft:overworld";
    private static final String NETHER = "minecraft:the_nether";

    private final TestClock clock = new TestClock();
    private final ActivityHistory history = new ActivityHistory(clock, Duration.ofSeconds(300), 1000);

    private ActivityEntry entry(UUID id, String name, ActivityType type, String dim, int x, int y, int z) {
        return new ActivityEntry(id, name, type, "minecraft:chest", dim, x, y, z, clock.millis());
    }

    @Test
    void lastInteractionsNearFindsNewestToucher() {
        UUID a = UUID.randomUUID();
        UUID b = UUID.randomUUID();
        history.record(entry(a, "A", ActivityType.OPEN_CONTAINER, OW, 10, 64, 10));
        clock.advance(Duration.ofSeconds(1));
        history.record(entry(b, "B", ActivityType.BLOCK_BREAK, OW, 11, 64, 10));
        List<ActivityEntry> r = history.lastInteractionsNear(OW, 10, 64, 10, 3, 5);
        assertEquals(2, r.size());
        assertEquals("B", r.get(0).playerName());
        assertEquals("A", r.get(1).playerName());
        assertEquals(1, history.lastInteractionsNear(OW, 10, 64, 10, 3, 1).size());
    }

    @Test
    void positionSamplesAreNotInteractions() {
        UUID a = UUID.randomUUID();
        history.record(entry(a, "A", ActivityType.POSITION, OW, 0, 64, 0));
        history.record(entry(a, "A", ActivityType.LOGIN, OW, 0, 64, 0));
        assertTrue(history.lastInteractionsNear(OW, 0, 64, 0, 5, 10).isEmpty());
        assertTrue(ActivityType.USE_ITEM.isInteraction());
        assertTrue(!ActivityType.CHANGE_DIMENSION.isInteraction());
    }

    @Test
    void radiusAndDimensionRespected() {
        UUID a = UUID.randomUUID();
        history.record(entry(a, "In", ActivityType.USE_BLOCK, OW, 5, 5, 5));
        history.record(entry(a, "Far", ActivityType.USE_BLOCK, OW, 6, 5, 5));
        history.record(entry(a, "High", ActivityType.USE_BLOCK, OW, 5, 6, 5));
        history.record(entry(a, "Nether", ActivityType.USE_BLOCK, NETHER, 5, 5, 5));
        List<ActivityEntry> r = history.lastInteractionsNear(OW, 5, 5, 5, 0, 10);
        assertEquals(1, r.size());
        assertEquals("In", r.get(0).playerName());
        assertEquals(3, history.lastInteractionsNear(OW, 5, 5, 5, 1, 10).size());
    }

    @Test
    void playersNearDeduplicatesPlayers() {
        UUID a = UUID.randomUUID();
        UUID b = UUID.randomUUID();
        history.record(entry(a, "A1", ActivityType.POSITION, OW, 0, 64, 0));
        clock.advance(Duration.ofSeconds(1));
        history.record(entry(b, "B", ActivityType.LOGIN, OW, 1, 64, 1));
        clock.advance(Duration.ofSeconds(1));
        history.record(entry(a, "A2", ActivityType.BLOCK_PLACE, OW, 2, 64, 2));
        List<ActivityEntry> r = history.playersNear(OW, 0, 64, 0, 5, Duration.ofSeconds(60));
        assertEquals(2, r.size());
        assertEquals("A2", r.get(0).playerName());
        assertEquals("B", r.get(1).playerName());
    }

    @Test
    void lookbackExcludesOldVisits() {
        UUID a = UUID.randomUUID();
        UUID b = UUID.randomUUID();
        history.record(entry(a, "Old", ActivityType.POSITION, OW, 0, 64, 0));
        clock.advance(Duration.ofSeconds(100));
        history.record(entry(b, "New", ActivityType.POSITION, OW, 0, 64, 0));
        List<ActivityEntry> r = history.playersNear(OW, 0, 64, 0, 5, Duration.ofSeconds(50));
        assertEquals(1, r.size());
        assertEquals("New", r.get(0).playerName());
        assertEquals(2, history.playersNear(OW, 0, 64, 0, 5, Duration.ofSeconds(100)).size());
    }

    @Test
    void oldEntriesExpireByWindow() {
        UUID a = UUID.randomUUID();
        history.record(entry(a, "A", ActivityType.USE_BLOCK, OW, 0, 64, 0));
        clock.advance(Duration.ofSeconds(299));
        assertEquals(1, history.lastInteractionsNear(OW, 0, 64, 0, 5, 10).size());
        clock.advance(Duration.ofSeconds(2));
        assertTrue(history.lastInteractionsNear(OW, 0, 64, 0, 5, 10).isEmpty());
        assertTrue(history.snapshot().isEmpty());
    }

    @Test
    void busyServerStaysBounded() {
        ActivityHistory h = new ActivityHistory(clock, Duration.ofSeconds(300), 20_000);
        UUID[] players = new UUID[100];
        for (int i = 0; i < players.length; i++) {
            players[i] = UUID.randomUUID();
        }
        int n = 0;
        for (int round = 0; round < 400; round++) {
            for (int p = 0; p < players.length; p++) {
                h.record(new ActivityEntry(players[p], "P" + p, ActivityType.POSITION, "t" + n, OW, p, 64, round, clock.millis()));
                n++;
            }
        }
        List<ActivityEntry> snap = h.snapshot();
        assertEquals(20_000, snap.size());
        assertEquals("t20000", snap.get(0).target());
        assertEquals(100, h.playersNear(OW, 50, 64, 200, 1000, Duration.ofSeconds(60)).size());
    }

    @Test
    void updateLimitsTrimsImmediately() {
        UUID a = UUID.randomUUID();
        for (int i = 0; i < 5; i++) {
            history.record(entry(a, "A" + i, ActivityType.USE_BLOCK, OW, 0, 0, 0));
        }
        history.updateLimits(Duration.ofSeconds(300), 2);
        assertEquals(2, history.snapshot().size());
        assertEquals("A3", history.snapshot().get(0).playerName());
    }

    @Test
    void invalidLimitsAreRejected() {
        Duration ok = Duration.ofSeconds(300);
        assertThrows(IllegalArgumentException.class, () -> new ActivityHistory(clock, ok, 0));
        assertThrows(IllegalArgumentException.class, () -> new ActivityHistory(clock, ok, -1));
        assertThrows(IllegalArgumentException.class, () -> new ActivityHistory(clock, Duration.ZERO, 10));
        assertThrows(IllegalArgumentException.class, () -> new ActivityHistory(clock, Duration.ofSeconds(-1), 10));
        assertThrows(IllegalArgumentException.class, () -> history.updateLimits(ok, -5));
        assertThrows(IllegalArgumentException.class, () -> history.updateLimits(Duration.ofSeconds(-1), 10));
        history.record(entry(UUID.randomUUID(), "A", ActivityType.USE_BLOCK, OW, 0, 0, 0));
        assertEquals(1, history.snapshot().size());
    }

    @Test
    void targetNamespace() {
        assertEquals("create", new ActivityEntry(UUID.randomUUID(), "A", ActivityType.USE_BLOCK, "create:belt", OW, 0, 0, 0, 0).targetNamespace());
        assertEquals("minecraft", new ActivityEntry(UUID.randomUUID(), "A", ActivityType.USE_BLOCK, "stone", OW, 0, 0, 0, 0).targetNamespace());
    }
}
