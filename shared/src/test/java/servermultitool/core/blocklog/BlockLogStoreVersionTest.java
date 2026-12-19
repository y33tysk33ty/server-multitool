package servermultitool.core.blocklog;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** A block log that moves between Minecraft versions: older records stay searchable but are never rolled back. */
class BlockLogStoreVersionTest {
    private static final SearchQuery ALL = new SearchQuery(Optional.empty(), Optional.empty(), 0, Optional.empty(),
            Optional.empty(), 0, Set.of(), Optional.empty(), 1);
    @TempDir
    Path dir;
    private Path db;

    @BeforeEach
    void setUp() {
        db = dir.resolve("blocklog.db");
    }

    /** One record per call, told apart by x. */
    private static void place(BlockLogStore s, long time, int x) throws SQLException {
        s.insert(List.of(new BlockLogRecord(time, "minecraft:overworld", x, 64, 0, new Actor("p1", "Steve"),
                Action.PLACE, "minecraft:stone", 1, "")));
    }

    private static List<Integer> rollable(BlockLogStore s) throws SQLException {
        return s.candidates(ALL, 100).stream().map(r -> r.record().x()).toList();
    }

    /** A file as SMT 0.1.1 and older leave it: no note of the Minecraft version. */
    private void forgetVersion() throws SQLException {
        try (Connection c = DriverManager.getConnection("jdbc:sqlite:" + db.toAbsolutePath());
                Statement st = c.createStatement()) {
            st.execute("DROP TABLE meta");
        }
    }

    private void oldFile() throws SQLException {
        BlockLogStore s = BlockLogStore.open(db, "1.20.1");
        place(s, 100, 1);
        place(s, 200, 2);
        s.close();
        forgetVersion();
    }

    @Test
    void aNewFileWasNeverMoved() throws SQLException {
        BlockLogStore s = BlockLogStore.open(db, "1.21.1");
        assertEquals(0, s.movedAtMillis());
        place(s, 100, 1);
        s.close();
        s = BlockLogStore.open(db, "1.21.1");
        assertEquals(0, s.movedAtMillis());
        assertEquals(List.of(1), rollable(s));
        s.close();
    }

    @Test
    void aFileWithoutAVersionBelongsTo1201() throws SQLException {
        oldFile();
        BlockLogStore s = BlockLogStore.open(db, "1.20.1");
        assertEquals(0, s.movedAtMillis());
        assertEquals(List.of(2, 1), rollable(s));
        assertEquals(0, s.countBeforeMove(ALL));
        s.close();
    }

    @Test
    void movedRecordsAreFoundButNotRolledBack() throws SQLException {
        oldFile();
        BlockLogStore s = BlockLogStore.open(db, "1.21.1");
        assertEquals(2, s.search(ALL, 100, 0).size());
        assertEquals(List.of(), rollable(s));
        assertEquals(2, s.countBeforeMove(ALL));
        place(s, s.movedAtMillis() + 1, 3);
        assertEquals(List.of(3), rollable(s));
        assertEquals(2, s.countBeforeMove(ALL));
        s.close();
        s = BlockLogStore.open(db, "1.21.1"); // and a plain restart changes nothing
        assertEquals(List.of(3), rollable(s));
        s.close();
    }

    @Test
    void aRollbackCutOffBeforeTheMoveIsClosed() throws SQLException {
        BlockLogStore s = BlockLogStore.open(db, "1.20.1");
        place(s, 100, 1);
        long cut = s.startRollback(150, "Alex", "user:Steve", "running");
        s.saveRollbackPart(cut, List.of(new Snapshot(new Position("minecraft:overworld", 1, 64, 0), "minecraft:stone",
                null)), List.of(s.candidates(ALL, 1).get(0).id()));
        assertTrue(s.cutOffRollback().isPresent());
        s.close();

        s = BlockLogStore.open(db, "1.21.1");
        assertTrue(s.cutOffRollback().isEmpty());
        assertEquals(List.of(), s.recentRollbacks(10));
        assertTrue(s.hasRollbacksBeforeMove());
        assertEquals(1, s.rolledBackBy(cut).size());
        assertEquals(0, s.countBeforeMove(ALL)); // it was rolled back already
        long fresh = s.startRollback(s.movedAtMillis() + 1, "Alex", "user:Steve", "done");
        assertEquals(List.of(fresh), s.recentRollbacks(10).stream().map(RollbackInfo::id).toList());
        s.close();
    }

    @Test
    void everyMoveCounts() throws SQLException {
        BlockLogStore s = BlockLogStore.open(db, "1.20.1");
        place(s, 100, 1);
        s.close();
        s = BlockLogStore.open(db, "1.21.1");
        long first = s.movedAtMillis();
        place(s, first + 1, 2);
        s.close();
        s = BlockLogStore.open(db, "1.20.1");
        assertTrue(s.movedAtMillis() > first);
        place(s, s.movedAtMillis() + 1, 3);
        assertEquals(List.of(3), rollable(s));
        assertEquals(2, s.countBeforeMove(ALL));
        s.close();
    }

    @Test
    void aRecordFromAFastClockStaysOffLimits() throws SQLException {
        long later = System.currentTimeMillis() + 3_600_000;
        BlockLogStore s = BlockLogStore.open(db, "1.20.1");
        place(s, later, 1);
        s.close();
        s = BlockLogStore.open(db, "1.21.1");
        assertEquals(List.of(), rollable(s));
        assertFalse(s.movedAtMillis() < later);
        s.close();
    }
}
