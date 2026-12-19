package servermultitool.core.blocklog;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class BlockLogStoreTest {
    private static final Actor STEVE = Actor.player(UUID.fromString("00000000-0000-0000-0000-000000000001"), "Steve");
    private static final Actor ALEX = Actor.player(UUID.fromString("00000000-0000-0000-0000-000000000002"), "Alex");

    @TempDir
    Path dir;

    private BlockLogStore store;

    @BeforeEach
    void setUp() throws SQLException {
        store = BlockLogStore.open(dir.resolve("data").resolve("blocklog.db"), "1.20.1");
    }

    @AfterEach
    void tearDown() {
        store.close();
    }

    private static BlockLogRecord rec(long t, Actor a, Action act, String target, int x) {
        return new BlockLogRecord(t, "minecraft:overworld", x, 64, 0, a, act, target, 1, "");
    }

    private static SearchQuery all() {
        return new SearchQuery(
                Optional.empty(), Optional.empty(), 0, Optional.empty(), Optional.empty(), 0, Set.of(),
                Optional.empty(), 1);
    }

    private static SearchQuery withActorKey(String key) {
        return new SearchQuery(
                Optional.of(key), Optional.empty(), 0, Optional.empty(), Optional.empty(), 0, Set.of(),
                Optional.empty(), 1);
    }

    @Test
    void searchWithNoFiltersReturnsNewestFirst() throws SQLException {
        store.insert(List.of(
                rec(100, STEVE, Action.PLACE, "minecraft:stone", 0),
                rec(300, STEVE, Action.BREAK, "minecraft:dirt", 1),
                rec(200, ALEX, Action.PLACE, "minecraft:chest", 2)));
        List<BlockLogRecord> found = store.search(all(), 10, 0);
        assertEquals(List.of(300L, 200L, 100L), found.stream().map(BlockLogRecord::timeMillis).toList());
        assertEquals("minecraft:dirt", found.get(0).target());
        assertEquals(STEVE, found.get(0).actor());
        assertEquals(64, found.get(0).y());
    }

    @Test
    void filtersByActorKey() throws SQLException {
        store.insert(List.of(rec(1, STEVE, Action.PLACE, "a", 0), rec(2, ALEX, Action.PLACE, "b", 0)));
        List<BlockLogRecord> found = store.search(withActorKey(ALEX.key()), 10, 0);
        assertEquals(1, found.size());
        assertEquals("b", found.get(0).target());
    }

    @Test
    void creeperKeyAlsoFindsCreeperBlastsStoredUnderTheTarget() throws SQLException {
        store.insert(List.of(
                rec(1, Actor.cause("creeper"), Action.EXPLOSION, "a", 0),
                rec(2, Actor.creeperTargeting(UUID.fromString(STEVE.key()), "Steve"), Action.EXPLOSION, "b", 0),
                rec(3, STEVE, Action.EXPLOSION, "c", 0),
                rec(4, Actor.cause("tnt"), Action.EXPLOSION, "d", 0)));
        List<BlockLogRecord> found = store.search(withActorKey("#creeper"), 10, 0);
        assertEquals(List.of("b", "a"), found.stream().map(BlockLogRecord::target).toList());
    }

    @Test
    void aNameLookedUpToAnIdWithoutRecordsFallsBackToTheNameInTheLog() throws SQLException {
        // an offline-mode server that has forgotten the name looks it up online and gets another account's id
        store.insert(List.of(rec(1, STEVE, Action.PLACE, "a", 0)));
        assertEquals(Optional.of(STEVE.key()), store.keyForName("steve", Optional.of(ALEX.key())));
        assertEquals(Optional.of(STEVE.key()), store.keyForName("Steve", Optional.empty()));
    }

    @Test
    void anIdWithRecordsWinsOverTheNameInTheLog() throws SQLException {
        store.insert(List.of(
                rec(1, STEVE, Action.PLACE, "a", 0),
                rec(2, Actor.player(UUID.fromString(ALEX.key()), "Steve"), Action.PLACE, "b", 0)));
        assertEquals(Optional.of(ALEX.key()), store.keyForName("Steve", Optional.of(ALEX.key())));
    }

    @Test
    void aNameUsedByTwoIdsIsSearchedByName() throws SQLException {
        store.insert(List.of(
                rec(1, STEVE, Action.PLACE, "a", 0),
                rec(2, Actor.player(UUID.fromString(ALEX.key()), "Steve"), Action.PLACE, "b", 0)));
        assertEquals(Optional.empty(), store.keyForName("Steve", Optional.of(new UUID(0, 9).toString())));
    }

    @Test
    void aNameNobodyUsedKeepsTheLookedUpId() throws SQLException {
        assertEquals(Optional.of(ALEX.key()), store.keyForName("Alex", Optional.of(ALEX.key())));
    }

    @Test
    void filtersByAction() throws SQLException {
        store.insert(List.of(rec(1, STEVE, Action.PLACE, "a", 0), rec(2, STEVE, Action.BREAK, "b", 0)));
        SearchQuery q = new SearchQuery(
                Optional.empty(), Optional.empty(), 0, Optional.empty(), Optional.empty(), 0,
                EnumSet.of(Action.BREAK), Optional.empty(), 1);
        List<BlockLogRecord> found = store.search(q, 10, 0);
        assertEquals(1, found.size());
        assertEquals(Action.BREAK, found.get(0).action());
    }

    @Test
    void filtersByTarget() throws SQLException {
        store.insert(List.of(
                rec(1, STEVE, Action.PLACE, "minecraft:chest", 0), rec(2, STEVE, Action.PLACE, "minecraft:dirt", 0)));
        SearchQuery q = new SearchQuery(
                Optional.empty(), Optional.empty(), 0, Optional.empty(), Optional.empty(), 0, Set.of(),
                Optional.of("minecraft:chest"), 1);
        assertEquals(1, store.search(q, 10, 0).size());
    }

    @Test
    void filtersByCenterAndRadius() throws SQLException {
        store.insert(List.of(
                rec(1, STEVE, Action.PLACE, "in", 10),
                rec(2, STEVE, Action.PLACE, "out", 11),
                rec(3, STEVE, Action.PLACE, "inNeg", -10)));
        SearchQuery q = new SearchQuery(
                Optional.empty(), Optional.empty(), 0, Optional.of("minecraft:overworld"),
                Optional.of(new int[] {0, 64, 0}), 10, Set.of(), Optional.empty(), 1);
        List<String> targets = store.search(q, 10, 0).stream().map(BlockLogRecord::target).toList();
        assertEquals(List.of("inNeg", "in"), targets);
    }

    @Test
    void radiusAlsoLimitsY() throws SQLException {
        store.insert(List.of(
                new BlockLogRecord(1, "minecraft:overworld", 0, 74, 0, STEVE, Action.PLACE, "in", 1, ""),
                new BlockLogRecord(2, "minecraft:overworld", 0, 75, 0, STEVE, Action.PLACE, "out", 1, "")));
        SearchQuery q = new SearchQuery(
                Optional.empty(), Optional.empty(), 0, Optional.of("minecraft:overworld"),
                Optional.of(new int[] {0, 64, 0}), 10, Set.of(), Optional.empty(), 1);
        assertEquals(List.of("in"), store.search(q, 10, 0).stream().map(BlockLogRecord::target).toList());
    }

    @Test
    void filtersBySinceMillis() throws SQLException {
        store.insert(List.of(rec(100, STEVE, Action.PLACE, "old", 0), rec(200, STEVE, Action.PLACE, "new", 0)));
        SearchQuery q = new SearchQuery(
                Optional.empty(), Optional.empty(), 150, Optional.empty(), Optional.empty(), 0, Set.of(),
                Optional.empty(), 1);
        assertEquals(List.of("new"), store.search(q, 10, 0).stream().map(BlockLogRecord::target).toList());
    }

    @Test
    void limitAndOffsetPageThroughResults() throws SQLException {
        List<BlockLogRecord> rows = new ArrayList<>();
        for (int i = 1; i <= 15; i++) {
            rows.add(rec(i, STEVE, Action.PLACE, "t" + i, 0));
        }
        store.insert(rows);
        List<BlockLogRecord> page2 = store.search(all(), 10, 10);
        assertEquals(List.of(5L, 4L, 3L, 2L, 1L), page2.stream().map(BlockLogRecord::timeMillis).toList());
    }

    @Test
    void purgeDeletesAtMostMaxRows() throws SQLException {
        store.insert(List.of(
                rec(1, STEVE, Action.PLACE, "a", 0),
                rec(2, STEVE, Action.PLACE, "b", 0),
                rec(3, STEVE, Action.PLACE, "c", 0),
                rec(100, STEVE, Action.PLACE, "keep", 0)));
        assertEquals(2, store.purgeOlderThan(50, 2));
        assertEquals(2, store.count());
        assertEquals(1, store.purgeOlderThan(50, 2));
        assertEquals(1, store.count());
        assertEquals(100, store.oldestMillis());
    }

    @Test
    void purgeWithNegativeMaxRowsDeletesNothing() throws SQLException {
        store.insert(List.of(rec(1, STEVE, Action.PLACE, "a", 0), rec(2, STEVE, Action.PLACE, "b", 0)));
        assertEquals(0, store.purgeOlderThan(50, -1));
        assertEquals(2, store.count());
    }

    @Test
    void everyActionRoundTrips() throws SQLException {
        List<BlockLogRecord> rows = new ArrayList<>();
        long t = 1;
        for (Action a : Action.values()) {
            rows.add(rec(t++, STEVE, a, "t", 0));
        }
        store.insert(rows);
        List<BlockLogRecord> found = store.search(all(), 100, 0);
        for (int i = 0; i < rows.size(); i++) {
            assertEquals(rows.get(rows.size() - 1 - i).action(), found.get(i).action());
        }
    }

    @Test
    void unknownStoredActionRaisesSqlException() throws SQLException {
        store.insert(List.of(rec(1, STEVE, Action.PLACE, "a", 0)));
        try (java.sql.Connection raw = java.sql.DriverManager.getConnection(
                        "jdbc:sqlite:" + dir.resolve("data").resolve("blocklog.db"));
                java.sql.Statement st = raw.createStatement()) {
            st.executeUpdate("UPDATE log SET action = 'bogus'");
        }
        assertThrows(SQLException.class, () -> store.search(all(), 10, 0));
    }

    @Test
    void actorNameMatchesDisplayCaseInsensitively() throws SQLException {
        store.insert(List.of(rec(1, STEVE, Action.PLACE, "a", 0), rec(2, ALEX, Action.PLACE, "b", 0)));
        SearchQuery q = new SearchQuery(
                Optional.empty(), Optional.of("steve"), 0, Optional.empty(), Optional.empty(), 0, Set.of(),
                Optional.empty(), 1);
        List<BlockLogRecord> found = store.search(q, 10, 0);
        assertEquals(1, found.size());
        assertEquals("Steve", found.get(0).actor().display());
    }

    @Test
    void displayNameIsKeptAsItWasAtRecordTime() throws SQLException {
        Actor renamed = new Actor(STEVE.key(), "Steve2");
        store.insert(List.of(rec(1, STEVE, Action.PLACE, "a", 0), rec(2, renamed, Action.PLACE, "b", 0)));
        List<BlockLogRecord> found = store.search(withActorKey(STEVE.key()), 10, 0);
        assertEquals("Steve2", found.get(0).actor().display());
        assertEquals("Steve", found.get(1).actor().display());
    }

    @Test
    void detailAndAmountRoundTrip() throws SQLException {
        store.insert(List.of(new BlockLogRecord(
                5, "minecraft:the_nether", 1, 2, 3, Actor.cause("tnt"), Action.EXPLOSION, "minecraft:tnt", 7,
                "facing=north")));
        BlockLogRecord r = store.search(all(), 1, 0).get(0);
        assertEquals("minecraft:the_nether", r.world());
        assertEquals(7, r.amount());
        assertEquals("facing=north", r.detail());
        assertEquals(Actor.cause("tnt"), r.actor());
    }

    @Test
    void emptyStoreHasZeroOldestAndCount() throws SQLException {
        assertEquals(0, store.count());
        assertEquals(0, store.oldestMillis());
    }

    @Test
    void fileSizeIsPositiveAfterInsert() throws SQLException {
        store.insert(List.of(rec(1, STEVE, Action.PLACE, "a", 0)));
        assertTrue(store.fileSizeBytes() > 0);
    }

    @Test
    void openingUnderARegularFileThrowsSqlException() throws IOException {
        Path file = dir.resolve("plain.txt");
        Files.writeString(file, "x");
        assertThrows(SQLException.class, () -> BlockLogStore.open(file.resolve("sub").resolve("blocklog.db"), "1.20.1"));
    }

    @Test
    void reopenKeepsRows() throws SQLException {
        Path db = dir.resolve("reopen.db");
        BlockLogStore first = BlockLogStore.open(db, "1.20.1");
        first.insert(List.of(rec(1, STEVE, Action.PLACE, "a", 0)));
        first.close();
        BlockLogStore second = BlockLogStore.open(db, "1.20.1");
        try {
            assertEquals(1, second.count());
            assertEquals("a", second.search(all(), 10, 0).get(0).target());
        } finally {
            second.close();
        }
    }

    // ---- 0.0.6: payloads, candidates, rollbacks ----

    private static BlockLogRecord withPayload(long t, Actor a, Action act, String target, int x, byte[] payload) {
        return new BlockLogRecord(t, "minecraft:overworld", x, 64, 0, a, act, target, 1, "", "", payload,
                PayloadRule.ALWAYS, 0);
    }

    private static byte[] bytes(int n, int fill) {
        byte[] b = new byte[n];
        java.util.Arrays.fill(b, (byte) fill);
        return b;
    }

    private long idOf(long time) throws SQLException {
        for (StoredRecord s : store.candidates(all(), 1000)) {
            if (s.record().timeMillis() == time) {
                return s.id();
            }
        }
        throw new AssertionError("no record at time " + time);
    }

    @Test
    void payloadRoundTrip() throws SQLException {
        store.insert(List.of(
                withPayload(1, STEVE, Action.BREAK, "minecraft:chest", 0, new byte[] {1, 2, 3}),
                withPayload(2, STEVE, Action.BREAK, "minecraft:chest", 1, new byte[0]),
                rec(3, STEVE, Action.BREAK, "minecraft:stone", 2)));
        List<StoredRecord> found = store.candidates(all(), 10);
        assertEquals(List.of(3L, 2L, 1L), found.stream().map(s -> s.record().timeMillis()).toList());
        StoredRecord none = found.get(0);
        StoredRecord marker = found.get(1);
        StoredRecord kept = found.get(2);
        assertFalse(none.hasPayload());
        assertFalse(none.payloadDropped());
        assertFalse(marker.hasPayload());
        assertTrue(marker.payloadDropped());
        assertTrue(kept.hasPayload());
        assertFalse(kept.payloadDropped());
        assertArrayEquals(new byte[] {1, 2, 3}, store.payload(kept.id()));
        assertNull(store.payload(marker.id()));
        assertNull(store.payload(none.id()));
        assertEquals(3, store.payloadBytes());
    }

    @Test
    void extraAndRollbackIdRoundTrip() throws SQLException {
        store.insert(List.of(new BlockLogRecord(1, "minecraft:overworld", 0, 64, 0, STEVE, Action.PLACE,
                "minecraft:stone", 1, "", "minecraft:water[level=0]", null, PayloadRule.NONE, 0)));
        BlockLogRecord r = store.search(all(), 1, 0).get(0);
        assertEquals("minecraft:water[level=0]", r.extra());
        assertEquals(0, r.rollbackId());
        assertNull(r.payload());
    }

    @Test
    void tenArgumentConstructorDefaultsTheNewParts() {
        BlockLogRecord r = rec(1, STEVE, Action.PLACE, "a", 0);
        assertEquals("", r.extra());
        assertNull(r.payload());
        assertEquals(PayloadRule.NONE, r.payloadRule());
        assertEquals(0, r.rollbackId());
    }

    @Test
    void trimDropsOldestPayloadsNeverSnapshots() throws SQLException {
        store.insert(List.of(
                withPayload(1, STEVE, Action.BREAK, "c", 0, bytes(100, 1)),
                withPayload(2, STEVE, Action.BREAK, "c", 1, bytes(100, 2)),
                withPayload(3, STEVE, Action.BREAK, "c", 2, bytes(100, 3))));
        long rb = store.startRollback(10, "Admin", "player:Steve time:1h", "done");
        store.saveRollbackPart(rb, List.of(new Snapshot(new Position("minecraft:overworld", 9, 64, 9), "minecraft:chest",
                bytes(100, 9))), List.of());
        assertEquals(400, store.payloadBytes());

        assertEquals(2, store.trimPayloads(250));

        assertEquals(200, store.payloadBytes());
        assertNull(store.payload(idOf(1)));
        assertNull(store.payload(idOf(2)));
        assertArrayEquals(bytes(100, 3), store.payload(idOf(3)));
        List<Snapshot> snaps = store.snapshots(rb);
        assertEquals(1, snaps.size());
        assertArrayEquals(bytes(100, 9), snaps.get(0).data());
        StoredRecord trimmed = store.candidates(all(), 10).get(2);
        assertTrue(trimmed.payloadDropped());
        assertFalse(trimmed.hasPayload());
        assertEquals(0, store.trimPayloads(250));
    }

    @Test
    void trimNeverGoesBelowSnapshotsAlone() throws SQLException {
        store.insert(List.of(withPayload(1, STEVE, Action.BREAK, "c", 0, bytes(50, 1))));
        long rb = store.startRollback(10, "Admin", "f", "done");
        store.saveRollbackPart(rb, List.of(new Snapshot(new Position("w", 0, 0, 0), "s", bytes(100, 9))), List.of());
        assertEquals(1, store.trimPayloads(10));
        assertEquals(100, store.payloadBytes());
        assertArrayEquals(bytes(100, 9), store.snapshots(rb).get(0).data());
    }

    @Test
    void payloadsFullWhenSnapshotsFillCap() throws SQLException {
        store.insert(List.of(withPayload(1, STEVE, Action.BREAK, "c", 0, bytes(100, 1))));
        assertFalse(store.payloadsFull(150));
        long rb = store.startRollback(10, "Admin", "f", "done");
        store.saveRollbackPart(rb, List.of(new Snapshot(new Position("w", 0, 0, 0), "s", bytes(100, 9))), List.of());
        assertFalse(store.payloadsFull(150)); // 200 in all, but snapshots alone are under the cap
        assertTrue(store.payloadsFull(100));
        assertTrue(store.payloadsFull(99));
    }

    @Test
    void payloadBytesSurviveReopen() throws SQLException {
        Path db = dir.resolve("reopen-payload.db");
        BlockLogStore first = BlockLogStore.open(db, "1.20.1");
        first.insert(List.of(withPayload(1, STEVE, Action.BREAK, "c", 0, bytes(30, 1))));
        long rb = first.startRollback(10, "Admin", "f", "done");
        first.saveRollbackPart(rb, List.of(new Snapshot(new Position("w", 0, 0, 0), "s", bytes(20, 9))), List.of());
        first.close();
        BlockLogStore second = BlockLogStore.open(db, "1.20.1");
        try {
            assertEquals(50, second.payloadBytes());
        } finally {
            second.close();
        }
    }

    @Test
    void purgeAlsoDropsPayloadsOfPurgedRecords() throws SQLException {
        store.insert(List.of(
                withPayload(1, STEVE, Action.BREAK, "c", 0, bytes(10, 1)),
                withPayload(100, STEVE, Action.BREAK, "c", 1, bytes(20, 2))));
        long oldId = idOf(1);
        assertEquals(1, store.purgeOlderThan(50, 10));
        assertEquals(20, store.payloadBytes());
        assertNull(store.payload(oldId));
    }

    @Test
    void candidatesSkipRolledBack() throws SQLException {
        store.insert(List.of(
                rec(1, STEVE, Action.BREAK, "a", 0),
                rec(2, STEVE, Action.BREAK, "b", 0),
                rec(3, STEVE, Action.BREAK, "c", 0),
                rec(4, ALEX, Action.BREAK, "d", 0)));
        long rb = store.startRollback(10, "Admin", "f", "done");
        store.markRolledBack(List.of(idOf(1), idOf(3)), rb);
        List<StoredRecord> found = store.candidates(withActorKey(STEVE.key()), 10);
        assertEquals(List.of("b"), found.stream().map(s -> s.record().target()).toList());
        assertEquals(0, found.get(0).record().rollbackId());
        // search still shows them, with the mark
        List<BlockLogRecord> all = store.search(withActorKey(STEVE.key()), 10, 0);
        assertEquals(List.of(rb, 0L, rb), all.stream().map(BlockLogRecord::rollbackId).toList());
    }

    @Test
    void saveRollbackPartStoresSnapshotsAndMarksTogether() throws SQLException {
        store.insert(List.of(rec(1, STEVE, Action.BREAK, "a", 0), rec(2, STEVE, Action.BREAK, "b", 0)));
        long rb = store.startRollback(10, "Admin", "f", "running");
        Snapshot first = new Snapshot(new Position("w", 0, 0, 0), "minecraft:air", null);
        Snapshot second = new Snapshot(new Position("w", 1, 0, 0), "minecraft:chest", bytes(10, 1));
        store.saveRollbackPart(rb, List.of(first), List.of(idOf(1)));
        store.saveRollbackPart(rb, List.of(second), List.of(idOf(2)));

        assertEquals(10, store.payloadBytes());
        List<Snapshot> snaps = store.snapshots(rb);
        assertEquals(List.of(second.pos(), first.pos()), snaps.stream().map(Snapshot::pos).toList());
        assertTrue(store.candidates(withActorKey(STEVE.key()), 10).isEmpty());
    }

    @Test
    void saveRollbackPartIsAllOrNothing() throws SQLException {
        store.insert(List.of(rec(1, STEVE, Action.BREAK, "a", 0)));
        long rb = store.startRollback(10, "Admin", "f", "running");
        Snapshot broken = new Snapshot(new Position(null, 0, 0, 0), "minecraft:air", null); // world NOT NULL
        assertThrows(SQLException.class, () -> store.saveRollbackPart(rb, List.of(broken), List.of(idOf(1))));

        assertEquals(1, store.candidates(withActorKey(STEVE.key()), 10).size(), "mark rolled back with the snapshots");
        assertTrue(store.snapshots(rb).isEmpty());
    }

    @Test
    void candidatesAreNewestFirstAndLimited() throws SQLException {
        store.insert(List.of(
                rec(1, STEVE, Action.BREAK, "a", 0),
                rec(3, STEVE, Action.BREAK, "c", 0),
                rec(2, STEVE, Action.BREAK, "b", 0)));
        assertEquals(List.of("c", "b"),
                store.candidates(all(), 2).stream().map(s -> s.record().target()).toList());
    }

    @Test
    void newestPlacerFindsLatestPlaceOfThatBlock() throws SQLException {
        store.insert(List.of(
                rec(1, STEVE, Action.PLACE, "minecraft:chest", 5),
                rec(2, ALEX, Action.PLACE, "minecraft:chest", 5),
                rec(3, STEVE, Action.PLACE, "minecraft:dirt", 5),
                rec(4, STEVE, Action.BREAK, "minecraft:chest", 5),
                rec(5, STEVE, Action.PLACE, "minecraft:chest", 6)));
        assertEquals(Optional.of(ALEX.key()), store.newestPlacer("minecraft:overworld", 5, 64, 0, "minecraft:chest"));
        assertEquals(Optional.of(STEVE.key()), store.newestPlacer("minecraft:overworld", 5, 64, 0, "minecraft:dirt"));
        assertEquals(Optional.empty(), store.newestPlacer("minecraft:overworld", 5, 64, 0, "minecraft:barrel"));
        assertEquals(Optional.empty(), store.newestPlacer("minecraft:overworld", 5, 65, 0, "minecraft:chest"));
        assertEquals(Optional.empty(), store.newestPlacer("minecraft:the_nether", 5, 64, 0, "minecraft:chest"));
    }

    @Test
    void changedLaterIgnoresSameActorAndOlder() throws SQLException {
        store.insert(List.of(
                rec(10, STEVE, Action.BREAK, "a", 1),  // A: Alex changed it later
                rec(20, ALEX, Action.PLACE, "x", 1),
                rec(10, STEVE, Action.BREAK, "b", 2),  // B: only Steve again later
                rec(20, STEVE, Action.PLACE, "x", 2),
                rec(10, STEVE, Action.BREAK, "c", 3),  // C: Alex was there before
                rec(5, ALEX, Action.PLACE, "x", 3),
                rec(10, STEVE, Action.BREAK, "d", 4),  // D: nobody else
                rec(10, STEVE, Action.BREAK, "e", 5),  // E: Alex only died there later
                rec(20, ALEX, Action.DEATH, "x", 5)));
        List<StoredRecord> steves = store.candidates(withActorKey(STEVE.key()), 100);
        Set<Position> changed = store.changedLater(steves, STEVE.key());
        assertEquals(Set.of(new Position("minecraft:overworld", 1, 64, 0)), changed);
        assertEquals(Set.of(), store.changedLater(List.of(), STEVE.key()));
    }

    @Test
    void undoUnmarksRecords() throws SQLException {
        store.insert(List.of(rec(1, STEVE, Action.BREAK, "a", 0), rec(2, STEVE, Action.BREAK, "b", 0)));
        long rb1 = store.startRollback(10, "Admin", "f", "done");
        long rb2 = store.startRollback(11, "Admin", "g", "done");
        store.markRolledBack(List.of(idOf(1)), rb1);
        store.markRolledBack(List.of(idOf(2)), rb2);
        assertEquals(0, store.candidates(all(), 10).size());
        store.unmark(rb1);
        assertEquals(List.of("a"), store.candidates(all(), 10).stream().map(s -> s.record().target()).toList());
    }

    @Test
    void rollbacksAreListedNewestFirstWithState() throws SQLException {
        long a = store.startRollback(10, "Admin", "player:Steve time:1h", "running");
        long b = store.startRollback(20, "Mod", "radius:5 time:2h", "running");
        store.setRollbackState(a, "done");
        assertEquals(List.of(
                        new RollbackInfo(b, 20, "Mod", "radius:5 time:2h", "running"),
                        new RollbackInfo(a, 10, "Admin", "player:Steve time:1h", "done")),
                store.recentRollbacks(5));
        assertEquals(1, store.recentRollbacks(1).size());
    }

    @Test
    void cutOffRollbackIsTheNewestLeftRunningThatDidSomething() throws SQLException {
        assertEquals(Optional.empty(), store.cutOffRollback());
        store.insert(List.of(rec(1, STEVE, Action.BREAK, "a", 0)));
        long finished = store.startRollback(10, "Admin", "f", "done");
        store.saveRollbackPart(finished, List.of(new Snapshot(new Position("w", 0, 0, 0), "s", null)), List.of());
        long cut = store.startRollback(20, "Admin", "player:Steve time:1h", "running");
        assertEquals(Optional.empty(), store.cutOffRollback(), "nothing saved for it yet, so nothing to undo");

        store.saveRollbackPart(cut, List.of(), List.of(idOf(1)));
        assertEquals(Optional.of(new RollbackInfo(cut, 20, "Admin", "player:Steve time:1h", "running")),
                store.cutOffRollback());

        long empty = store.startRollback(30, "Admin", "g", "running");
        assertEquals(cut, store.cutOffRollback().orElseThrow().id());
        store.saveRollbackPart(empty, List.of(new Snapshot(new Position("w", 1, 0, 0), "s", null)), List.of());
        assertEquals(empty, store.cutOffRollback().orElseThrow().id());

        store.setRollbackState(empty, "undone");
        store.setRollbackState(cut, "undone");
        store.setRollbackState(finished, "undoing");
        assertEquals("undoing", store.cutOffRollback().orElseThrow().state(), "an undo that never finished");
        store.setRollbackState(finished, "undone");
        assertEquals(Optional.empty(), store.cutOffRollback());
    }

    @Test
    void snapshotsComeBackNewestFirstAcrossCalls() throws SQLException {
        long rb = store.startRollback(10, "Admin", "f", "running");
        store.saveRollbackPart(rb, List.of(
                new Snapshot(new Position("w", 1, 0, 0), "s1", null),
                new Snapshot(new Position("w", 2, 0, 0), "s2", new byte[] {7})), List.of());
        store.saveRollbackPart(rb, List.of(new Snapshot(new Position("w", 3, 0, 0), "s3", null)), List.of());
        List<Snapshot> snaps = store.snapshots(rb);
        assertEquals(List.of("s3", "s2", "s1"), snaps.stream().map(Snapshot::state).toList());
        assertEquals(new Position("w", 2, 0, 0), snaps.get(1).pos());
        assertArrayEquals(new byte[] {7}, snaps.get(1).data());
        assertNull(snaps.get(0).data());
        assertEquals(1, store.payloadBytes());
    }

    @Test
    void dropOldRollbacksKeepsNewestAndFreesTheirSnapshots() throws SQLException {
        long a = store.startRollback(10, "Admin", "f", "done");
        long b = store.startRollback(20, "Admin", "f", "done");
        long c = store.startRollback(30, "Admin", "f", "done");
        store.saveRollbackPart(a, List.of(new Snapshot(new Position("w", 0, 0, 0), "s", bytes(10, 1))), List.of());
        store.saveRollbackPart(b, List.of(new Snapshot(new Position("w", 0, 0, 0), "s", bytes(20, 1))), List.of());
        store.saveRollbackPart(c, List.of(new Snapshot(new Position("w", 0, 0, 0), "s", bytes(40, 1))), List.of());
        store.dropOldRollbacks(2);
        assertEquals(List.of(c, b), store.recentRollbacks(5).stream().map(RollbackInfo::id).toList());
        assertEquals(List.of(), store.snapshots(a));
        assertEquals(60, store.payloadBytes());
    }

    @Test
    void plainThenPayloadRecordsInOneInsertAllLand() throws SQLException {
        store.insert(List.of(
                rec(1, STEVE, Action.BREAK, "a", 0),
                withPayload(2, STEVE, Action.BREAK, "b", 1, new byte[] {4, 5})));
        store.insert(List.of(
                rec(3, ALEX, Action.PLACE, "c", 2),
                withPayload(4, ALEX, Action.BREAK, "d", 3, new byte[] {6}),
                rec(5, STEVE, Action.PLACE, "e", 4)));
        List<StoredRecord> found = store.candidates(all(), 10);
        assertEquals(List.of("e", "d", "c", "b", "a"), found.stream().map(s -> s.record().target()).toList());
        assertEquals(List.of(ALEX, ALEX), List.of(found.get(1).record().actor(), found.get(2).record().actor()));
        assertEquals(3, found.get(1).record().x());
        assertEquals(2, found.get(2).record().x());
        assertArrayEquals(new byte[] {4, 5}, store.payload(idOf(2)));
        assertArrayEquals(new byte[] {6}, store.payload(idOf(4)));
        assertFalse(found.get(0).hasPayload());
        assertEquals(3, store.payloadBytes());
    }

    @Test
    void failedInsertLeavesPayloadBytesUnchanged() throws SQLException {
        store.insert(List.of(withPayload(1, STEVE, Action.BREAK, "a", 0, bytes(10, 1))));
        BlockLogRecord broken = new BlockLogRecord(2, "minecraft:overworld", 0, 64, 0, STEVE, null, "b", 1, "");
        assertThrows(NullPointerException.class, () -> store.insert(List.of(
                withPayload(2, STEVE, Action.BREAK, "c", 1, bytes(20, 2)), broken)));
        assertEquals(10, store.payloadBytes());
        assertEquals(1, store.count());
        // the store still works after the failure
        store.insert(List.of(withPayload(3, STEVE, Action.BREAK, "d", 2, bytes(5, 3))));
        assertEquals(15, store.payloadBytes());
    }

    @Test
    void changedLaterWithNoActorCountsAnyone() throws SQLException {
        store.insert(List.of(
                rec(10, STEVE, Action.BREAK, "a", 1),
                rec(20, STEVE, Action.PLACE, "x", 1),
                rec(10, STEVE, Action.BREAK, "b", 2)));
        List<StoredRecord> recs = store.candidates(all(), 100).stream()
                .filter(s -> s.record().timeMillis() == 10).toList();
        assertEquals(Set.of(new Position("minecraft:overworld", 1, 64, 0)), store.changedLater(recs, null));
    }

    @Test
    void changedLaterCountsRolledBackNewerRecordsAndKeepsWorldsApart() throws SQLException {
        store.insert(List.of(
                rec(10, STEVE, Action.BREAK, "a", 1),
                rec(20, ALEX, Action.PLACE, "x", 1),
                rec(10, STEVE, Action.BREAK, "b", 2),
                new BlockLogRecord(20, "minecraft:the_nether", 2, 64, 0, ALEX, Action.PLACE, "x", 1, "")));
        long alexOverworld = store.candidates(all(), 100).stream()
                .filter(s -> s.record().actor().equals(ALEX) && s.record().world().equals("minecraft:overworld")
                        && s.record().x() == 1)
                .findFirst().orElseThrow().id();
        long rb = store.startRollback(30, "Admin", "f", "done");
        store.markRolledBack(List.of(alexOverworld), rb); // Alex's later place at (1, 64, 0) was rolled back
        assertEquals(rb, store.search(withActorKey(ALEX.key()), 10, 0).stream()
                .filter(r -> r.world().equals("minecraft:overworld")).findFirst().orElseThrow().rollbackId());
        List<StoredRecord> steves = store.candidates(withActorKey(STEVE.key()), 100);
        // still counts: the block there may still be Alex's; Alex's nether place at x 2 is another world
        assertEquals(Set.of(new Position("minecraft:overworld", 1, 64, 0)), store.changedLater(steves, STEVE.key()));
    }

    @Test
    void recordsCanBeRolledBackAgainAfterUndo() throws SQLException {
        store.insert(List.of(rec(1, STEVE, Action.BREAK, "a", 0)));
        long id = idOf(1);
        long rb1 = store.startRollback(10, "Admin", "f", "done");
        store.markRolledBack(List.of(id), rb1);
        store.unmark(rb1);
        long rb2 = store.startRollback(20, "Admin", "f", "done");
        store.markRolledBack(List.of(id), rb2);
        assertEquals(0, store.candidates(all(), 10).size());
        assertEquals(rb2, store.search(all(), 1, 0).get(0).rollbackId());
        store.unmark(rb1); // the old rollback no longer owns the mark
        assertEquals(0, store.candidates(all(), 10).size());
    }

    @Test
    void rolledBackByListsThatRollbacksRecordsNewestFirst() throws SQLException {
        store.insert(List.of(rec(1, STEVE, Action.BREAK, "a", 0), rec(2, STEVE, Action.PLACE, "b", 1),
                rec(3, STEVE, Action.BREAK, "c", 2)));
        long rb1 = store.startRollback(10, "Admin", "f", "done");
        long rb2 = store.startRollback(11, "Admin", "g", "done");
        store.markRolledBack(List.of(idOf(1), idOf(2)), rb1);
        store.markRolledBack(List.of(idOf(3)), rb2);
        assertEquals(List.of("b", "a"), store.rolledBackBy(rb1).stream().map(BlockLogRecord::target).toList());
        assertEquals(List.of(), store.rolledBackBy(999));
    }

    @Test
    void changedSinceFindsSpotsAnyoneChangedAfterThatTime() throws SQLException {
        store.insert(List.of(
                rec(5, STEVE, Action.BREAK, "a", 1),   // before: not counted
                rec(20, ALEX, Action.CONTAINER_PUT, "a", 2),     // after, a container change
                rec(20, STEVE, Action.DEATH, "a", 3),  // a death changes no block
                rec(20, STEVE, Action.PLACE, "a", 4)));
        Set<Position> spots = Set.of(pos(1), pos(2), pos(3), pos(4), pos(5));
        assertEquals(Set.of(pos(2), pos(4)), store.changedSince(spots, 10));
        assertEquals(Set.of(), store.changedSince(Set.of(), 10));
    }

    @Test
    void unmarkCanKeepSkippedSpotsMarked() throws SQLException {
        store.insert(List.of(rec(1, STEVE, Action.BREAK, "a", 1), rec(2, STEVE, Action.CONTAINER_TAKE, "b", 2)));
        long rb = store.startRollback(10, "Admin", "f", "done");
        store.markRolledBack(List.of(idOf(1), idOf(2)), rb);
        store.unmark(rb, Set.of(pos(2)));
        assertEquals(List.of("a"), store.candidates(all(), 10).stream().map(s -> s.record().target()).toList());
    }

    private static Position pos(int x) {
        return new Position("minecraft:overworld", x, 64, 0);
    }

    @Test
    void newestPlacersAnswersManySpotsAtOnce() throws SQLException {
        store.insert(List.of(
                rec(1, STEVE, Action.PLACE, "minecraft:chest", 5),
                rec(2, ALEX, Action.PLACE, "minecraft:chest", 5),
                rec(3, STEVE, Action.PLACE, "minecraft:dirt", 5),
                rec(5, STEVE, Action.PLACE, "minecraft:chest", 6)));
        BlockLogStore.Spot chest5 = new BlockLogStore.Spot(pos(5), "minecraft:chest");
        BlockLogStore.Spot dirt5 = new BlockLogStore.Spot(pos(5), "minecraft:dirt");
        BlockLogStore.Spot chest6 = new BlockLogStore.Spot(pos(6), "minecraft:chest");
        BlockLogStore.Spot barrel5 = new BlockLogStore.Spot(pos(5), "minecraft:barrel");
        BlockLogStore.Spot nether = new BlockLogStore.Spot(new Position("minecraft:the_nether", 5, 64, 0),
                "minecraft:chest");
        assertEquals(java.util.Map.of(chest5, ALEX.key(), dirt5, STEVE.key(), chest6, STEVE.key()),
                store.newestPlacers(List.of(chest5, dirt5, chest6, barrel5, nether)));
        assertEquals(java.util.Map.of(), store.newestPlacers(List.of()));
    }

    @Test
    void contentsChecksAreSavedWithThePartAndTheNewestWins() throws SQLException {
        store.insert(List.of(rec(1, STEVE, Action.BREAK, "a", 0), rec(2, STEVE, Action.BREAK, "b", 0)));
        long rb = store.startRollback(10, "Admin", "f", "running");
        Position chest = new Position("w", 1, 2, 3);
        Position barrel = new Position("w", 4, 5, 6);
        store.saveRollbackPart(rb, List.of(new Snapshot(chest, "minecraft:chest", null)), List.of(idOf(1)),
                List.of(new ContentsHash.Check(chest, "before", "left1")));
        store.saveRollbackPart(rb, List.of(new Snapshot(barrel, "minecraft:barrel", null)), List.of(idOf(2)),
                List.of(new ContentsHash.Check(chest, "before", "left2"),
                        new ContentsHash.Check(barrel, "", "left3")));
        long other = store.startRollback(11, "Admin", "g", "running");
        store.saveRollbackPart(other, List.of(), List.of(), List.of(new ContentsHash.Check(chest, "x", "y")));

        assertEquals(Map.of(chest, new ContentsHash.Check(chest, "before", "left2"),
                barrel, new ContentsHash.Check(barrel, "", "left3")), store.contentsChecks(rb));
        assertEquals(Map.of(), store.contentsChecks(999));
    }

    @Test
    void contentsChecksGoWithTheirPartWhenItFails() throws SQLException {
        store.insert(List.of(rec(1, STEVE, Action.BREAK, "a", 0)));
        long rb = store.startRollback(10, "Admin", "f", "running");
        Snapshot broken = new Snapshot(new Position(null, 0, 0, 0), "minecraft:air", null); // world NOT NULL
        Position chest = new Position("w", 1, 2, 3);
        assertThrows(SQLException.class, () -> store.saveRollbackPart(rb, List.of(broken), List.of(idOf(1)),
                List.of(new ContentsHash.Check(chest, "b", "l"))));
        assertEquals(Map.of(), store.contentsChecks(rb));
    }

    @Test
    void droppingOldRollbacksAlsoForgetsTheirContentsChecks() throws SQLException {
        Position chest = new Position("w", 1, 2, 3);
        long a = store.startRollback(10, "Admin", "f", "done");
        long b = store.startRollback(20, "Admin", "f", "done");
        store.saveRollbackPart(a, List.of(), List.of(), List.of(new ContentsHash.Check(chest, "b", "l")));
        store.saveRollbackPart(b, List.of(), List.of(), List.of(new ContentsHash.Check(chest, "b2", "l2")));
        store.dropOldRollbacks(1);
        assertEquals(Map.of(), store.contentsChecks(a));
        assertEquals(1, store.contentsChecks(b).size());
    }

    @Test
    void deleteRollbackForgetsARollbackThatNeverStarted() throws SQLException {
        long a = store.startRollback(10, "Admin", "f", "done");
        long b = store.startRollback(20, "Admin", "g", "running");
        store.deleteRollback(b);
        assertEquals(List.of(a), store.recentRollbacks(5).stream().map(RollbackInfo::id).toList());
    }

    @Test
    void contentsChecksTableIsAddedToAnOlderDatabase() throws SQLException {
        Path db = dir.resolve("older.db");
        BlockLogStore first = BlockLogStore.open(db, "1.20.1");
        long rb = first.startRollback(10, "Admin", "f", "done");
        first.close();
        try (java.sql.Connection c = java.sql.DriverManager.getConnection("jdbc:sqlite:" + db.toAbsolutePath());
                java.sql.Statement st = c.createStatement()) {
            st.execute("DROP TABLE rollback_contents"); // as an earlier 0.0.6 build left it
        }
        BlockLogStore again = BlockLogStore.open(db, "1.20.1");
        try {
            Position chest = new Position("w", 1, 2, 3);
            again.saveRollbackPart(rb, List.of(), List.of(), List.of(new ContentsHash.Check(chest, "b", "l")));
            assertEquals(1, again.contentsChecks(rb).size());
        } finally {
            again.close();
        }
    }
}
