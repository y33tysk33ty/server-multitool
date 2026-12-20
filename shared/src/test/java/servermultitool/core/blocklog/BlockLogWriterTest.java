package servermultitool.core.blocklog;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.nio.file.Path;
import java.sql.SQLException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import servermultitool.testutil.TestClock;

class BlockLogWriterTest {
    private static final Actor STEVE = Actor.player(UUID.fromString("00000000-0000-0000-0000-000000000001"), "Steve");
    private static final Duration LONG = Duration.ofHours(1);
    private static final Duration TIMEOUT = Duration.ofSeconds(10);
    private static final Actor ALEX = Actor.player(UUID.fromString("00000000-0000-0000-0000-000000000002"), "Alex");
    private static final String WORLD = "minecraft:overworld";
    private static final String CHEST = "minecraft:chest";
    private static final long NO_CAP = Long.MAX_VALUE;

    @TempDir
    Path dir;

    private BlockLogStore store;
    private final TestClock clock = new TestClock();
    private final List<String> warnings = new CopyOnWriteArrayList<>();

    @BeforeEach
    void setUp() throws SQLException {
        store = BlockLogStore.open(dir.resolve("blocklog.db"), "1.20.1");
    }

    @AfterEach
    void tearDown() {
        store.close();
    }

    private static BlockLogRecord rec(long t, int x) {
        return new BlockLogRecord(t, "minecraft:overworld", x, 64, 0, STEVE, Action.PLACE, "minecraft:stone", 1, "");
    }

    private static final Duration QUICK_RETRY = Duration.ofMillis(20);
    private static final Duration RETRY_FOR = Duration.ofMillis(200);

    private BlockLogWriter writer(int cap, int days) {
        return new BlockLogWriter(store, clock, cap, 50, LONG, LONG, () -> days, () -> true, () -> NO_CAP,
                warnings::add, 5_000, QUICK_RETRY, RETRY_FOR);
    }

    private static void waitFor(java.util.function.BooleanSupplier done) throws InterruptedException {
        long end = System.nanoTime() + TIMEOUT.toNanos();
        while (!done.getAsBoolean()) {
            if (System.nanoTime() > end) {
                throw new AssertionError("timed out");
            }
            Thread.sleep(10);
        }
    }

    private long countOrMinus() {
        try {
            return store.count();
        } catch (SQLException e) {
            return -1;
        }
    }

    @Test
    void aShortDatabaseOutageDoesNotStopRecording() throws Exception {
        BlockLogWriter w = new BlockLogWriter(store, clock, 1000, 50, LONG, LONG, () -> 30, () -> true,
                () -> NO_CAP, warnings::add, 5_000, QUICK_RETRY, Duration.ofSeconds(30));
        try (java.sql.Connection other = java.sql.DriverManager.getConnection(
                "jdbc:sqlite:" + dir.resolve("blocklog.db").toAbsolutePath());
             java.sql.Statement st = other.createStatement()) {
            st.executeUpdate("ALTER TABLE log RENAME TO log_away");
            w.offer(rec(clock.millis(), 1));
            w.start();
            waitFor(() -> !warnings.isEmpty()); // the first failed try
            w.offer(rec(clock.millis(), 2)); // still taken while it waits
            st.executeUpdate("ALTER TABLE log_away RENAME TO log");
            waitFor(() -> countOrMinus() == 2);
        }
        w.flushAndStop(TIMEOUT);
        assertFalse(w.failed());
        assertTrue(warnings.get(0).contains("trying again"), warnings.toString());
        assertTrue(warnings.get(warnings.size() - 1).contains("saving again"), warnings.toString());
    }

    @Test
    void aDatabaseThatStaysBrokenStopsRecordingAfterTheRetryTime() throws Exception {
        BlockLogWriter w = writer(1000, 30);
        store.close();
        w.offer(rec(clock.millis(), 1));
        w.start();
        waitFor(() -> w.failed() && warnings.size() >= 2); // the line comes just after the flag
        assertTrue(warnings.get(warnings.size() - 1)
                .startsWith("Block Log stopped recording because the database failed: "), warnings.toString());
        assertFalse(w.offer(rec(clock.millis(), 2)));
    }

    @Test
    void writesQueuedRecordsOnStop() throws SQLException {
        BlockLogWriter w = writer(1000, 30);
        w.start();
        for (int i = 0; i < 10; i++) {
            assertTrue(w.offer(rec(clock.millis(), i)));
        }
        w.flushAndStop(TIMEOUT);
        assertEquals(10, store.count());
        assertEquals(0, w.queued());
        assertTrue(warnings.isEmpty());
    }

    @Test
    void overCapDropsOldestAndWarnsOnce() throws SQLException {
        BlockLogWriter w = writer(100, 30);
        for (int i = 0; i < 250; i++) {
            w.offer(rec(clock.millis(), i));
        }
        assertEquals(150, w.dropped());
        assertEquals(100, w.queued());
        w.start();
        w.flushAndStop(TIMEOUT);
        assertEquals(100, store.count());
        assertEquals(1, warnings.size());
        assertTrue(warnings.get(0).startsWith("Block Log is behind; dropped "));
        List<BlockLogRecord> newest = store.search(
                new SearchQuery(java.util.Optional.empty(), java.util.Optional.empty(), 0, java.util.Optional.empty(),
                        java.util.Optional.empty(), 0, java.util.Set.of(), java.util.Optional.empty(), 1),
                1, 0);
        assertEquals(249, newest.get(0).x());
    }

    @Test
    void offerAllDropsOldestToo() throws SQLException {
        BlockLogWriter w = writer(10, 30);
        List<BlockLogRecord> batch = new ArrayList<>();
        for (int i = 0; i < 25; i++) {
            batch.add(rec(clock.millis(), i));
        }
        w.offerAll(batch);
        assertEquals(15, w.dropped());
        assertEquals(10, w.queued());
        w.start();
        w.flushAndStop(TIMEOUT);
        assertEquals(10, store.count());
        assertEquals(1, warnings.size());
    }

    @Test
    void purgeFailureWarnsOnceAndStopsRecording() throws InterruptedException {
        BlockLogWriter w = writer(1000, 30);
        w.offer(rec(clock.millis(), 1));
        store.close();
        w.start();
        waitFor(w::failed);
        w.flushAndStop(TIMEOUT);
        assertTrue(w.failed());
        assertEquals(2, warnings.size(), warnings.toString());
        assertTrue(warnings.get(1).startsWith("Block Log stopped recording"), warnings.toString());
        assertFalse(w.offer(rec(clock.millis(), 2)));
        assertEquals(0, w.queued());
    }

    @Test
    void insertFailureWarnsOnceAndStopsRecording() throws SQLException, InterruptedException {
        BlockLogWriter w = writer(1000, 30);
        // a null detail violates NOT NULL, so the insert throws while the purge succeeds
        BlockLogRecord bad = new BlockLogRecord(
                clock.millis(), "minecraft:overworld", 0, 64, 0, STEVE, Action.PLACE, "minecraft:stone", 1, null);
        w.offer(rec(clock.millis(), 1));
        w.offer(bad);
        w.start();
        waitFor(w::failed);
        w.flushAndStop(TIMEOUT);
        assertTrue(w.failed());
        assertEquals(2, warnings.size(), warnings.toString());
        assertTrue(warnings.get(1).startsWith("Block Log stopped recording"), warnings.toString());
        assertFalse(w.offer(rec(clock.millis(), 2)));
        assertEquals(0, w.queued());
        assertEquals(0, store.count());
    }

    @Test
    void warningNamesRecordsDroppedByTheCall() {
        BlockLogWriter w = writer(10, 30);
        List<BlockLogRecord> batch = new ArrayList<>();
        for (int i = 0; i < 25; i++) {
            batch.add(rec(clock.millis(), i));
        }
        w.offerAll(batch);
        assertEquals(List.of("Block Log is behind; dropped 15 oldest records"), warnings);
    }

    @Test
    void laterOverflowWarnsAgainAfterQueueEmptied() {
        BlockLogWriter w = writer(5, 30);
        for (int i = 0; i < 8; i++) {
            w.offer(rec(clock.millis(), i));
        }
        assertEquals(1, warnings.size());
        w.flushNow();
        assertEquals(0, w.queued());
        for (int i = 0; i < 8; i++) {
            w.offer(rec(clock.millis(), i));
        }
        assertEquals(2, warnings.size());
    }

    @Test
    void purgeOnStartDeletesRecordsOlderThanRetention() throws SQLException {
        long now = clock.millis();
        long day = 86_400_000L;
        store.insert(List.of(rec(now - 40 * day, 1), rec(now - 31 * day, 2), rec(now - 29 * day, 3), rec(now, 4)));
        BlockLogWriter w = writer(1000, 30);
        w.start();
        w.flushAndStop(TIMEOUT);
        assertEquals(2, store.count());
    }

    @Test
    void purgeSavesQueuedRecordsBetweenChunks() throws SQLException {
        long day = 86_400_000L;
        long old = clock.millis() - 40 * day;
        store.insert(List.of(rec(old, 1), rec(old, 2)));
        BlockLogWriter w = new BlockLogWriter(store, clock, 1000, 50, LONG, LONG, () -> 30, () -> true, () -> NO_CAP,
                warnings::add, 1);
        w.offer(rec(clock.millis(), 3));
        // an old queued record is saved after the first chunk, so a later chunk of the same purge removes it
        w.offer(rec(old, 4));
        w.purgeNow();
        assertEquals(0, w.queued());
        assertEquals(1, store.count());
        assertTrue(warnings.isEmpty(), warnings.toString());
    }

    @Test
    void failureWithoutMessageNamesTheExceptionType() {
        BlockLogWriter w = new BlockLogWriter(store, clock, 1000, 50, LONG, LONG,
                () -> {
                    throw new IllegalStateException();
                }, () -> true, () -> NO_CAP, warnings::add);
        w.start();
        w.flushAndStop(TIMEOUT);
        assertTrue(w.failed());
        assertEquals(List.of("Block Log stopped recording because the database failed: IllegalStateException"),
                warnings);
    }

    @Test
    void offerAfterStopReturnsFalse() {
        BlockLogWriter w = writer(1000, 30);
        w.start();
        w.flushAndStop(TIMEOUT);
        assertFalse(w.offer(rec(clock.millis(), 1)));
    }

    // --- saved contents (0.0.6) ---

    private static BlockLogRecord place(long t, Actor a, int x) {
        return new BlockLogRecord(t, WORLD, x, 64, 0, a, Action.PLACE, CHEST, 1, "");
    }

    private static BlockLogRecord breakWith(long t, Actor a, int x, byte[] payload) {
        return new BlockLogRecord(t, WORLD, x, 64, 0, a, Action.BREAK, CHEST, 1, "", "", payload,
                PayloadRule.IF_NOT_OWNER, 0);
    }

    private static BlockLogRecord explosionWith(long t, Actor a, int x, byte[] payload) {
        return new BlockLogRecord(t, WORLD, x, 64, 0, a, Action.EXPLOSION, CHEST, 1, "", "", payload,
                PayloadRule.ALWAYS, 0);
    }

    private static BlockLogRecord takeWith(long t, Actor a, int x, byte[] payload) {
        return new BlockLogRecord(t, WORLD, x, 64, 0, a, Action.CONTAINER_TAKE, "minecraft:diamond_sword", 1, CHEST, "",
                payload, PayloadRule.IF_NOT_OWNER, 0);
    }

    private static byte[] bytes(int n, int fill) {
        byte[] b = new byte[n];
        java.util.Arrays.fill(b, (byte) fill);
        return b;
    }

    private BlockLogWriter contentsWriter(AtomicBoolean save, AtomicLong maxBytes) {
        return new BlockLogWriter(store, clock, 1000, 50, LONG, LONG, () -> 30, save::get, maxBytes::get,
                warnings::add);
    }

    private BlockLogWriter contentsWriter() {
        return contentsWriter(new AtomicBoolean(true), new AtomicLong(NO_CAP));
    }

    private static SearchQuery all() {
        return new SearchQuery(Optional.empty(), Optional.empty(), 0, Optional.empty(), Optional.empty(), 0,
                Set.of(), Optional.empty(), 1);
    }

    /** The stored record with this action at this x (newest first). */
    private StoredRecord stored(Action action, int x) throws SQLException {
        return store.candidates(all(), 100).stream()
                .filter(s -> s.record().action() == action && s.record().x() == x)
                .findFirst().orElseThrow();
    }

    @Test
    void ownerBreakingOwnBlockDropsPayload() throws SQLException {
        store.insert(List.of(place(1, STEVE, 0)));
        BlockLogWriter w = contentsWriter();
        w.offer(breakWith(2, STEVE, 0, bytes(10, 1)));
        w.flushNow();
        StoredRecord s = stored(Action.BREAK, 0);
        assertFalse(s.hasPayload());
        assertTrue(s.payloadDropped(), "a dropped payload reads as had contents, not kept");
        assertEquals(0, store.payloadBytes());
    }

    @Test
    void ownerPlacingAndBreakingInOneBatchDropsPayload() throws SQLException {
        BlockLogWriter w = contentsWriter();
        w.offerAll(List.of(place(1, STEVE, 0), breakWith(2, STEVE, 0, bytes(10, 1))));
        w.flushNow();
        assertTrue(stored(Action.BREAK, 0).payloadDropped());
    }

    @Test
    void unknownOwnerKeepsPayload() throws SQLException {
        BlockLogWriter w = contentsWriter();
        w.offer(breakWith(2, STEVE, 0, bytes(10, 1)));
        w.flushNow();
        StoredRecord s = stored(Action.BREAK, 0);
        assertTrue(s.hasPayload());
        assertArrayEquals(bytes(10, 1), store.payload(s.id()));
    }

    @Test
    void breakingSomeoneElsesBlockKeepsPayload() throws SQLException {
        store.insert(List.of(place(1, ALEX, 0)));
        BlockLogWriter w = contentsWriter();
        w.offer(breakWith(2, STEVE, 0, bytes(10, 1)));
        w.flushNow();
        assertTrue(stored(Action.BREAK, 0).hasPayload());
    }

    @Test
    void newestPlacerDecides() throws SQLException {
        // Alex placed it first, Steve placed it again later: Steve owns it now
        store.insert(List.of(place(1, ALEX, 0), place(2, STEVE, 0)));
        BlockLogWriter w = contentsWriter();
        w.offerAll(List.of(breakWith(3, STEVE, 0, bytes(10, 1)), breakWith(4, ALEX, 0, bytes(10, 2))));
        w.flushNow();
        List<StoredRecord> breaks = store.candidates(all(), 100).stream()
                .filter(s -> s.record().action() == Action.BREAK).toList();
        assertTrue(breaks.get(0).hasPayload(), "Alex breaking Steve's newer block keeps it");
        assertTrue(breaks.get(1).payloadDropped(), "Steve breaking his own block drops it");
    }

    @Test
    void explosionAlwaysKeeps() throws SQLException {
        store.insert(List.of(place(1, STEVE, 0)));
        BlockLogWriter w = contentsWriter();
        w.offer(explosionWith(2, STEVE, 0, bytes(10, 1)));
        w.flushNow();
        assertTrue(stored(Action.EXPLOSION, 0).hasPayload());
    }

    @Test
    void takeFromOwnChestDropsItemDetails() throws SQLException {
        store.insert(List.of(place(1, STEVE, 0)));
        BlockLogWriter w = contentsWriter();
        w.offer(takeWith(2, STEVE, 0, bytes(10, 1)));
        w.flushNow();
        assertTrue(stored(Action.CONTAINER_TAKE, 0).payloadDropped());
    }

    @Test
    void takeFromSomeoneElsesChestKeepsItemDetails() throws SQLException {
        store.insert(List.of(place(1, STEVE, 0)));
        BlockLogWriter w = contentsWriter();
        w.offer(takeWith(2, ALEX, 0, bytes(10, 1)));
        w.flushNow();
        assertTrue(stored(Action.CONTAINER_TAKE, 0).hasPayload());
    }

    @Test
    void saveContentsOffDropsAll() throws SQLException {
        AtomicBoolean save = new AtomicBoolean(false);
        BlockLogWriter w = contentsWriter(save, new AtomicLong(NO_CAP));
        w.offerAll(List.of(breakWith(1, STEVE, 0, bytes(10, 1)), explosionWith(2, STEVE, 1, bytes(10, 2)),
                takeWith(3, ALEX, 2, new byte[0])));
        w.flushNow();
        for (StoredRecord s : store.candidates(all(), 100)) {
            assertFalse(s.hasPayload(), s.toString());
            assertFalse(s.payloadDropped(), "contents saving off leaves no marker: " + s);
        }
        assertEquals(0, store.payloadBytes());
    }

    @Test
    void settingsAreReadEachBatch() throws SQLException {
        AtomicBoolean save = new AtomicBoolean(false);
        BlockLogWriter w = contentsWriter(save, new AtomicLong(NO_CAP));
        w.offer(breakWith(1, STEVE, 0, bytes(10, 1)));
        w.flushNow();
        save.set(true);
        w.offer(breakWith(2, STEVE, 1, bytes(10, 1)));
        w.flushNow();
        assertFalse(stored(Action.BREAK, 0).hasPayload());
        assertTrue(stored(Action.BREAK, 1).hasPayload());
    }

    @Test
    void undoDataFillingTheCapDropsNewContentsWithMarker() throws SQLException {
        long rb = store.startRollback(1, "Admin", "f", "done");
        store.saveRollbackPart(rb, List.of(new Snapshot(new Position(WORLD, 9, 9, 9), "s", bytes(100, 9))), List.of());
        BlockLogWriter w = contentsWriter(new AtomicBoolean(true), new AtomicLong(100));
        w.offer(explosionWith(2, STEVE, 0, bytes(10, 1)));
        w.flushNow();
        StoredRecord s = stored(Action.EXPLOSION, 0);
        assertFalse(s.hasPayload());
        assertTrue(s.payloadDropped());
        assertEquals(100, store.payloadBytes());
    }

    @Test
    void capTrimsAfterBatch() throws SQLException {
        AtomicLong cap = new AtomicLong(NO_CAP);
        BlockLogWriter w = contentsWriter(new AtomicBoolean(true), cap);
        w.offer(explosionWith(1, STEVE, 0, bytes(100, 1)));
        w.flushNow();
        cap.set(150);
        w.offer(explosionWith(2, STEVE, 1, bytes(100, 2)));
        w.flushNow();
        assertEquals(100, store.payloadBytes());
        assertTrue(stored(Action.EXPLOSION, 0).payloadDropped(), "oldest contents dropped first");
        assertArrayEquals(bytes(100, 2), store.payload(stored(Action.EXPLOSION, 1).id()));
    }

    @Test
    void recordsWithoutPayloadAreUntouched() throws SQLException {
        BlockLogWriter w = contentsWriter();
        w.offer(breakWith(1, STEVE, 0, null));
        w.flushNow();
        StoredRecord s = stored(Action.BREAK, 0);
        assertFalse(s.hasPayload());
        assertFalse(s.payloadDropped());
        assertNull(store.payload(s.id()));
    }
}
