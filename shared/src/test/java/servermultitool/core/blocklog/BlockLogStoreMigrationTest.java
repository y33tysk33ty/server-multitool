package servermultitool.core.blocklog;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class BlockLogStoreMigrationTest {
    @TempDir
    Path dir;

    private static SearchQuery all() {
        return new SearchQuery(
                Optional.empty(), Optional.empty(), 0, Optional.empty(), Optional.empty(), 0, Set.of(),
                Optional.empty(), 1);
    }

    /** The exact 0.0.5 schema, written by hand, with three rows. */
    private static void createA005Database(Path db) throws SQLException {
        try (Connection c = DriverManager.getConnection("jdbc:sqlite:" + db.toAbsolutePath());
                Statement st = c.createStatement()) {
            st.execute("CREATE TABLE names (id INTEGER PRIMARY KEY, name TEXT NOT NULL UNIQUE)");
            st.execute("CREATE TABLE actors (id INTEGER PRIMARY KEY, key TEXT NOT NULL,"
                    + " display TEXT NOT NULL, UNIQUE (key, display))");
            st.execute("CREATE TABLE log (id INTEGER PRIMARY KEY, time INTEGER NOT NULL,"
                    + " world INTEGER NOT NULL, x INTEGER NOT NULL, y INTEGER NOT NULL, z INTEGER NOT NULL,"
                    + " actor INTEGER NOT NULL, action TEXT NOT NULL, target INTEGER NOT NULL,"
                    + " amount INTEGER NOT NULL, detail TEXT NOT NULL)");
            st.execute("CREATE INDEX log_pos ON log (world, x, z, time)");
            st.execute("CREATE INDEX log_actor ON log (actor, time)");
            st.execute("CREATE INDEX log_time ON log (time)");
            st.execute("CREATE INDEX actors_display ON actors (display COLLATE NOCASE)");
            st.execute("INSERT INTO names (id, name) VALUES (1, 'minecraft:overworld'), (2, 'minecraft:stone'),"
                    + " (3, 'minecraft:chest')");
            st.execute("INSERT INTO actors (id, key, display) VALUES (1, '00000000-0000-0000-0000-000000000001',"
                    + " 'Steve')");
            st.execute("INSERT INTO log (time, world, x, y, z, actor, action, target, amount, detail) VALUES"
                    + " (100, 1, 0, 64, 0, 1, 'place', 2, 1, ''),"
                    + " (200, 1, 1, 64, 0, 1, 'break', 3, 1, 'facing=north'),"
                    + " (300, 1, 2, 64, 0, 1, 'take', 2, 5, 'minecraft:chest')");
        }
    }

    private static Set<String> logColumns(Path db) throws SQLException {
        Set<String> cols = new HashSet<>();
        try (Connection c = DriverManager.getConnection("jdbc:sqlite:" + db.toAbsolutePath());
                Statement st = c.createStatement();
                ResultSet rs = st.executeQuery("PRAGMA table_info(log)")) {
            while (rs.next()) {
                cols.add(rs.getString("name"));
            }
        }
        return cols;
    }

    @Test
    void migratesA005DatabaseKeepingRecords() throws SQLException {
        Path db = dir.resolve("blocklog.db");
        createA005Database(db);
        assertFalse(logColumns(db).contains("extra"));

        BlockLogStore store = BlockLogStore.open(db, "1.20.1");
        try {
            assertEquals(3, store.count());
            List<BlockLogRecord> found = store.search(all(), 10, 0);
            assertEquals(List.of(300L, 200L, 100L), found.stream().map(BlockLogRecord::timeMillis).toList());
            assertEquals("facing=north", found.get(1).detail());
            for (BlockLogRecord r : found) {
                assertEquals("", r.extra());
                assertEquals(0L, r.rollbackId());
            }
            List<StoredRecord> candidates = store.candidates(all(), 10);
            assertEquals(3, candidates.size());
            assertFalse(candidates.get(0).hasPayload());
            assertFalse(candidates.get(0).payloadDropped());
            assertEquals(0, store.payloadBytes());
            // the new tables work on a migrated file
            store.insert(List.of(new BlockLogRecord(400, "minecraft:overworld", 3, 64, 0,
                    new Actor("00000000-0000-0000-0000-000000000001", "Steve"), Action.PLACE, "minecraft:stone", 1,
                    "", "minecraft:air", new byte[] {1, 2}, PayloadRule.NONE, 0)));
            assertEquals(2, store.payloadBytes());
        } finally {
            store.close();
        }
        assertTrue(logColumns(db).containsAll(Set.of("extra", "rollback_id")));

        // opening again is a no-op migration
        BlockLogStore again = BlockLogStore.open(db, "1.20.1");
        try {
            assertEquals(4, again.count());
            assertEquals("minecraft:air", again.search(all(), 1, 0).get(0).extra());
        } finally {
            again.close();
        }
    }
}
