package servermultitool.core.blocklog;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Types;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.sqlite.SQLiteConfig;
import org.sqlite.SQLiteDataSource;

/**
 * The SQLite database behind the block log.
 *
 * <p>Threading: one connection is kept for the store's life and every public method is
 * {@code synchronized}, so one writer thread and search calls from another thread are safe.
 *
 * <p>Schema: world ids and targets live once in {@code names}; each (actor key, display name) pair
 * lives once in {@code actors}, so a search returns the display name as it was at record time.
 * Connections are opened through {@link SQLiteDataSource} rather than {@code DriverManager}
 * because a jar-in-jar driver may not be visible to DriverManager under Forge's class loaders.
 *
 * <p>Saved contents (0.0.6): a record's payload lives in {@code payloads}, keyed by the log row id;
 * a row with {@code data} NULL and size 0 means "had contents, not kept". Rollbacks keep what each
 * spot held before in {@code snapshots}, so undo can put it back, and in {@code rollback_contents} a
 * fingerprint of each container it changed (before, and as it left it), so undo can tell whether unlogged
 * automation moved items since. Saved bytes (payloads plus
 * snapshots) are summed once on open and then kept up to date after each committed change, so
 * {@link #payloadBytes()} costs nothing.
 *
 * <p>Minecraft versions (0.2.0): {@code meta} keeps which version wrote the file. Item details and some block names
 * differ between versions, so when another version opens it, everything up to that moment stays searchable but is
 * never offered for a rollback or undo again ({@link #movedAtMillis()}). The line is drawn by time, not by row id,
 * because ids start over once everything was purged.
 */
public final class BlockLogStore {
    private final Path dbFile;
    private final Connection conn;
    private final Map<String, Long> nameIds = new HashMap<>();
    private final Map<String, Long> actorIds = new HashMap<>();
    /** Records up to this time were written by another Minecraft version; 0 when there are none. */
    private final long movedAtMillis;
    /** Bytes of kept payload data; changed only after a commit. */
    private long payloadDataBytes;
    /** Bytes of snapshot data; changed only after a commit. */
    private long snapshotBytes;

    private BlockLogStore(Path dbFile, Connection conn, String minecraftVersion) throws SQLException {
        this.dbFile = dbFile;
        this.conn = conn;
        this.movedAtMillis = inTransaction(() -> noteVersion(minecraftVersion));
        this.payloadDataBytes = scalar("SELECT COALESCE(SUM(size), 0) FROM payloads");
        this.snapshotBytes = scalar("SELECT COALESCE(SUM(length(data)), 0) FROM snapshots");
    }

    /** Version that wrote the files of SMT 0.1.1 and older, which did not note it. */
    private static final String FIRST_VERSION = "1.20.1";

    /** @param minecraftVersion the running game's version, such as "1.21.1" */
    public static BlockLogStore open(Path dbFile, String minecraftVersion) throws SQLException {
        Connection conn = null;
        try {
            Path parent = dbFile.toAbsolutePath().getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            SQLiteConfig config = new SQLiteConfig();
            config.setJournalMode(SQLiteConfig.JournalMode.WAL);
            config.setSynchronous(SQLiteConfig.SynchronousMode.NORMAL);
            SQLiteDataSource source = new SQLiteDataSource(config);
            source.setUrl("jdbc:sqlite:" + dbFile.toAbsolutePath());
            conn = source.getConnection();
            createSchema(conn);
            return new BlockLogStore(dbFile, conn, minecraftVersion);
        } catch (IOException e) {
            throw new SQLException("Cannot create the block log folder: " + e.getMessage(), e);
        } catch (SQLException | RuntimeException e) {
            closeQuietly(conn);
            throw e;
        }
    }

    private static void createSchema(Connection conn) throws SQLException {
        try (Statement st = conn.createStatement()) {
            st.execute("CREATE TABLE IF NOT EXISTS meta (key TEXT PRIMARY KEY, value TEXT NOT NULL)");
            st.execute("CREATE TABLE IF NOT EXISTS names (id INTEGER PRIMARY KEY, name TEXT NOT NULL UNIQUE)");
            st.execute("CREATE TABLE IF NOT EXISTS actors (id INTEGER PRIMARY KEY, key TEXT NOT NULL,"
                    + " display TEXT NOT NULL, UNIQUE (key, display))");
            st.execute("CREATE TABLE IF NOT EXISTS log (id INTEGER PRIMARY KEY, time INTEGER NOT NULL,"
                    + " world INTEGER NOT NULL, x INTEGER NOT NULL, y INTEGER NOT NULL, z INTEGER NOT NULL,"
                    + " actor INTEGER NOT NULL, action TEXT NOT NULL, target INTEGER NOT NULL,"
                    + " amount INTEGER NOT NULL, detail TEXT NOT NULL,"
                    + " extra TEXT NOT NULL DEFAULT '', rollback_id INTEGER NOT NULL DEFAULT 0)");
            addMissingLogColumns(conn, st);
            st.execute("CREATE INDEX IF NOT EXISTS log_pos ON log (world, x, z, time)");
            st.execute("CREATE INDEX IF NOT EXISTS log_actor ON log (actor, time)");
            st.execute("CREATE INDEX IF NOT EXISTS log_time ON log (time)");
            st.execute("CREATE INDEX IF NOT EXISTS log_rollback ON log (rollback_id) WHERE rollback_id <> 0");
            st.execute("CREATE INDEX IF NOT EXISTS actors_display ON actors (display COLLATE NOCASE)");
            st.execute("CREATE TABLE IF NOT EXISTS payloads (log_id INTEGER PRIMARY KEY, time INTEGER NOT NULL,"
                    + " size INTEGER NOT NULL, data BLOB NULL)");
            // only rows that still hold data, so trimming never walks the already-trimmed ones
            st.execute("CREATE INDEX IF NOT EXISTS payloads_kept ON payloads (time, log_id) WHERE size > 0");
            st.execute("CREATE TABLE IF NOT EXISTS rollbacks (id INTEGER PRIMARY KEY, time INTEGER NOT NULL,"
                    + " actor TEXT NOT NULL, filters TEXT NOT NULL, state TEXT NOT NULL)");
            st.execute("CREATE TABLE IF NOT EXISTS snapshots (rollback_id INTEGER NOT NULL, seq INTEGER NOT NULL,"
                    + " world TEXT NOT NULL, x INTEGER NOT NULL, y INTEGER NOT NULL, z INTEGER NOT NULL,"
                    + " state TEXT NOT NULL, data BLOB NULL, PRIMARY KEY (rollback_id, seq))");
            // fingerprints are a few dozen bytes per container; not counted under the saved-contents cap
            st.execute("CREATE TABLE IF NOT EXISTS rollback_contents (rollback_id INTEGER NOT NULL,"
                    + " world TEXT NOT NULL, x INTEGER NOT NULL, y INTEGER NOT NULL, z INTEGER NOT NULL,"
                    + " before_hash TEXT NOT NULL, left_hash TEXT NOT NULL, PRIMARY KEY (rollback_id, world, x, y, z))");
        }
    }

    /** Brings a 0.0.5 log table up to date; its rows keep working with the column defaults. */
    private static void addMissingLogColumns(Connection conn, Statement st) throws SQLException {
        Set<String> columns = new HashSet<>();
        try (Statement info = conn.createStatement(); ResultSet rs = info.executeQuery("PRAGMA table_info(log)")) {
            while (rs.next()) {
                columns.add(rs.getString("name"));
            }
        }
        if (!columns.contains("extra")) {
            st.execute("ALTER TABLE log ADD COLUMN extra TEXT NOT NULL DEFAULT ''");
        }
        if (!columns.contains("rollback_id")) {
            st.execute("ALTER TABLE log ADD COLUMN rollback_id INTEGER NOT NULL DEFAULT 0");
        }
    }

    /**
     * Notes the running version; when another one wrote the file, draws the line at now (or the newest saved time, if
     * a clock ran ahead) and closes rollbacks that were cut off, since they can no longer be undone. Returns the line.
     */
    private long noteVersion(String running) throws SQLException {
        Optional<String> noted = meta("minecraft");
        boolean used = scalar("SELECT EXISTS (SELECT 1 FROM log) OR EXISTS (SELECT 1 FROM rollbacks)") != 0;
        String wrote = noted.orElse(used ? FIRST_VERSION : running);
        long line = Long.parseLong(meta("moved_at").orElse("0"));
        if (!wrote.equals(running)) {
            line = Math.max(line + 1, Math.max(System.currentTimeMillis(),
                    Math.max(scalar("SELECT COALESCE(MAX(time), 0) FROM log"),
                            scalar("SELECT COALESCE(MAX(time), 0) FROM rollbacks"))));
            setMeta("moved_at", Long.toString(line));
            try (Statement st = conn.createStatement()) {
                st.execute("UPDATE rollbacks SET state = 'closed' WHERE state IN ('running', 'undoing')");
            }
        }
        if (noted.isEmpty() || !wrote.equals(running)) {
            setMeta("minecraft", running);
        }
        return line;
    }

    private Optional<String> meta(String key) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement("SELECT value FROM meta WHERE key = ?")) {
            ps.setString(1, key);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? Optional.of(rs.getString(1)) : Optional.empty();
            }
        }
    }

    private void setMeta(String key, String value) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement("INSERT OR REPLACE INTO meta (key, value) VALUES (?,?)")) {
            ps.setString(1, key);
            ps.setString(2, value);
            ps.executeUpdate();
        }
    }

    /** Records and rollbacks up to this time came from another Minecraft version; 0 when there are none. */
    public long movedAtMillis() {
        return movedAtMillis;
    }

    /** Records these filters match that {@link #candidates} leaves out because another version wrote them. */
    public synchronized long countBeforeMove(SearchQuery q) throws SQLException {
        if (movedAtMillis == 0) {
            return 0;
        }
        StringBuilder sql = new StringBuilder("SELECT COUNT(*)" + RECORD_JOINS
                + " WHERE l.rollback_id = 0 AND l.time <= ?");
        List<Object> args = new ArrayList<>();
        args.add(movedAtMillis);
        appendFilters(q, sql, args);
        try (PreparedStatement ps = conn.prepareStatement(sql.toString())) {
            bind(ps, args);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getLong(1) : 0;
            }
        }
    }

    /** True when rollbacks exist that can no longer be undone because another Minecraft version made them. */
    public synchronized boolean hasRollbacksBeforeMove() throws SQLException {
        return scalar("SELECT EXISTS (SELECT 1 FROM rollbacks WHERE state <> 'undone' AND time <= " + movedAtMillis
                + ")") != 0;
    }

    /** Work run inside one transaction. */
    private interface SqlWork<T> {
        T run() throws SQLException;
    }

    /** Runs the work in one transaction; on failure rolls back and forgets ids handed out inside it. */
    private <T> T inTransaction(SqlWork<T> work) throws SQLException {
        return inTransaction(work, result -> {});
    }

    /**
     * Runs the work in one transaction. {@code onCommit} runs right after the commit (before anything
     * else can fail), so in-memory totals always follow what was committed. On failure rolls back and
     * forgets ids handed out inside it.
     */
    private <T> T inTransaction(SqlWork<T> work, java.util.function.Consumer<T> onCommit) throws SQLException {
        conn.setAutoCommit(false);
        Exception failure = null;
        try {
            T result = work.run();
            conn.commit();
            onCommit.accept(result);
            return result;
        } catch (SQLException | RuntimeException e) {
            failure = e;
            // ids handed out inside the failed transaction no longer exist
            nameIds.clear();
            actorIds.clear();
            try {
                conn.rollback();
            } catch (SQLException suppressed) {
                e.addSuppressed(suppressed);
            }
            throw e;
        } finally {
            try {
                conn.setAutoCommit(true);
            } catch (SQLException e) {
                if (failure == null) {
                    throw e;
                }
                failure.addSuppressed(e); // keep the original failure as the one reported
            }
        }
    }

    /**
     * Writes all records in one transaction, with their payload rows. A zero-length payload is saved
     * as "had contents, not kept"; a null payload saves no payload row. The payload rule is not stored.
     */
    public synchronized void insert(List<BlockLogRecord> records) throws SQLException {
        if (records.isEmpty()) {
            return;
        }
        inTransaction(() -> {
            long bytes = 0;
            try (PreparedStatement ps = conn.prepareStatement("INSERT INTO log"
                            + " (time, world, x, y, z, actor, action, target, amount, detail, extra, rollback_id)"
                            + " VALUES (?,?,?,?,?,?,?,?,?,?,?,?)");
                    PreparedStatement pay = conn.prepareStatement(
                            "INSERT INTO payloads (log_id, time, size, data) VALUES (?,?,?,?)")) {
                for (BlockLogRecord r : records) {
                    if (r.payload() != null) {
                        // the payload row needs this row's id, so this row is inserted alone; flush the
                        // earlier rows first (executeBatch clears bound parameters, so it must come before binding)
                        ps.executeBatch();
                    }
                    ps.setLong(1, r.timeMillis());
                    ps.setLong(2, nameId(r.world()));
                    ps.setInt(3, r.x());
                    ps.setInt(4, r.y());
                    ps.setInt(5, r.z());
                    ps.setLong(6, actorId(r.actor()));
                    ps.setString(7, r.action().id());
                    ps.setLong(8, nameId(r.target()));
                    ps.setInt(9, r.amount());
                    ps.setString(10, r.detail());
                    ps.setString(11, r.extra());
                    ps.setLong(12, r.rollbackId());
                    if (r.payload() == null) {
                        ps.addBatch();
                        continue;
                    }
                    ps.executeUpdate();
                    long logId = scalar("SELECT last_insert_rowid()");
                    byte[] data = r.payload();
                    pay.setLong(1, logId);
                    pay.setLong(2, r.timeMillis());
                    pay.setInt(3, data.length);
                    if (data.length == 0) {
                        pay.setNull(4, Types.BLOB);
                    } else {
                        pay.setBytes(4, data);
                    }
                    pay.executeUpdate();
                    bytes += data.length;
                }
                ps.executeBatch();
            }
            return bytes;
        }, bytes -> payloadDataBytes += bytes);
    }

    private long nameId(String name) throws SQLException {
        Long cached = nameIds.get(name);
        if (cached != null) {
            return cached;
        }
        long id;
        try (PreparedStatement ins = conn.prepareStatement("INSERT OR IGNORE INTO names (name) VALUES (?)")) {
            ins.setString(1, name);
            ins.executeUpdate();
        }
        try (PreparedStatement sel = conn.prepareStatement("SELECT id FROM names WHERE name = ?")) {
            sel.setString(1, name);
            try (ResultSet rs = sel.executeQuery()) {
                rs.next();
                id = rs.getLong(1);
            }
        }
        nameIds.put(name, id);
        return id;
    }

    private long actorId(Actor actor) throws SQLException {
        String cacheKey = actor.key() + '\n' + actor.display();
        Long cached = actorIds.get(cacheKey);
        if (cached != null) {
            return cached;
        }
        long id;
        try (PreparedStatement ins = conn.prepareStatement("INSERT OR IGNORE INTO actors (key, display) VALUES (?,?)")) {
            ins.setString(1, actor.key());
            ins.setString(2, actor.display());
            ins.executeUpdate();
        }
        try (PreparedStatement sel = conn.prepareStatement("SELECT id FROM actors WHERE key = ? AND display = ?")) {
            sel.setString(1, actor.key());
            sel.setString(2, actor.display());
            try (ResultSet rs = sel.executeQuery()) {
                rs.next();
                id = rs.getLong(1);
            }
        }
        actorIds.put(cacheKey, id);
        return id;
    }

    private static final String RECORD_COLUMNS = "l.time, w.name, l.x, l.y, l.z, a.key, a.display, l.action,"
            + " t.name, l.amount, l.detail, l.extra, l.rollback_id";
    private static final String RECORD_JOINS = " FROM log l JOIN names w ON w.id = l.world"
            + " JOIN actors a ON a.id = l.actor JOIN names t ON t.id = l.target";

    /** Matching records, newest first. Payloads are not loaded (always null). */
    public synchronized List<BlockLogRecord> search(SearchQuery q, int limit, int offset) throws SQLException {
        StringBuilder sql = new StringBuilder("SELECT " + RECORD_COLUMNS + RECORD_JOINS + " WHERE 1=1");
        List<Object> args = new ArrayList<>();
        appendFilters(q, sql, args);
        sql.append(" ORDER BY l.time DESC, l.id DESC LIMIT ? OFFSET ?");
        args.add(limit);
        args.add(offset);

        List<BlockLogRecord> out = new ArrayList<>();
        try (PreparedStatement ps = conn.prepareStatement(sql.toString())) {
            bind(ps, args);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    out.add(readRecord(rs));
                }
            }
        }
        return out;
    }

    /**
     * The actor key to use for a player name. {@code lookedUp} is the id the server knows for it; when nothing is
     * recorded under that id, the id recorded under this name is used instead. Offline-mode servers need this: a
     * name they have forgotten is looked up online and gives someone else's id. Empty means "search by name".
     */
    public synchronized Optional<String> keyForName(String name, Optional<String> lookedUp) throws SQLException {
        if (lookedUp.isPresent()) {
            try (PreparedStatement ps = conn.prepareStatement("SELECT 1 FROM actors WHERE key = ? LIMIT 1")) {
                ps.setString(1, lookedUp.get());
                try (ResultSet rs = ps.executeQuery()) {
                    if (rs.next()) {
                        return lookedUp;
                    }
                }
            }
        }
        List<String> keys = new ArrayList<>();
        try (PreparedStatement ps = conn.prepareStatement("SELECT DISTINCT key FROM actors"
                + " WHERE display = ? COLLATE NOCASE AND substr(key, 1, 1) <> '#' LIMIT 2")) {
            ps.setString(1, name);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    keys.add(rs.getString(1));
                }
            }
        }
        return keys.isEmpty() ? lookedUp : keys.size() == 1 ? Optional.of(keys.get(0)) : Optional.empty();
    }

    /**
     * Records a rollback with these filters may undo: matching records not already rolled back,
     * newest first, so the same record is never rolled back twice. Records another Minecraft version wrote are
     * left out ({@link #countBeforeMove}). Payloads are not loaded; use
     * {@link #payload} for records with {@code hasPayload}.
     */
    public synchronized List<StoredRecord> candidates(SearchQuery q, int limit) throws SQLException {
        StringBuilder sql = new StringBuilder("SELECT " + RECORD_COLUMNS + ", l.id, p.log_id IS NOT NULL, p.size"
                + RECORD_JOINS + " LEFT JOIN payloads p ON p.log_id = l.id WHERE l.rollback_id = 0");
        List<Object> args = new ArrayList<>();
        if (movedAtMillis > 0) {
            sql.append(" AND l.time > ?");
            args.add(movedAtMillis);
        }
        appendFilters(q, sql, args);
        sql.append(" ORDER BY l.time DESC, l.id DESC LIMIT ?");
        args.add(limit);

        List<StoredRecord> out = new ArrayList<>();
        try (PreparedStatement ps = conn.prepareStatement(sql.toString())) {
            bind(ps, args);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    boolean hasRow = rs.getBoolean(15);
                    boolean kept = hasRow && rs.getLong(16) > 0;
                    out.add(new StoredRecord(rs.getLong(14), readRecord(rs), kept, hasRow && !kept));
                }
            }
        }
        return out;
    }

    private static BlockLogRecord readRecord(ResultSet rs) throws SQLException {
        return new BlockLogRecord(
                rs.getLong(1), rs.getString(2), rs.getInt(3), rs.getInt(4), rs.getInt(5),
                new Actor(rs.getString(6), rs.getString(7)), actionFor(rs.getString(8)), rs.getString(9),
                rs.getInt(10), rs.getString(11), rs.getString(12), null, PayloadRule.NONE, rs.getLong(13));
    }

    private static void appendFilters(SearchQuery q, StringBuilder sql, List<Object> args) {
        if (q.sinceMillis() > 0) {
            sql.append(" AND l.time >= ?");
            args.add(q.sinceMillis());
        }
        q.actorKey().ifPresent(key -> {
            if (key.equals(Actor.CREEPER_KEY)) {
                // creeper blasts credited to their target are stored under the player's key
                sql.append(" AND l.actor IN (SELECT id FROM actors WHERE key = ?"
                        + " OR (substr(key, 1, 1) <> '#' AND substr(display, 1, ?) = ?))");
                args.add(key);
                args.add(Actor.CREEPER_TARGETING.length());
                args.add(Actor.CREEPER_TARGETING);
            } else {
                sql.append(" AND l.actor IN (SELECT id FROM actors WHERE key = ?)");
                args.add(key);
            }
        });
        q.actorName().ifPresent(name -> {
            sql.append(" AND l.actor IN (SELECT id FROM actors WHERE display = ? COLLATE NOCASE)");
            args.add(name);
        });
        q.world().ifPresent(world -> {
            sql.append(" AND w.name = ?");
            args.add(world);
        });
        q.center().ifPresent(c -> {
            sql.append(" AND l.x BETWEEN ? AND ? AND l.y BETWEEN ? AND ? AND l.z BETWEEN ? AND ?");
            int r = q.radius();
            args.add(c[0] - r);
            args.add(c[0] + r);
            args.add(c[1] - r);
            args.add(c[1] + r);
            args.add(c[2] - r);
            args.add(c[2] + r);
        });
        if (!q.actions().isEmpty()) {
            sql.append(" AND l.action IN (");
            boolean first = true;
            for (Action a : q.actions()) {
                sql.append(first ? "?" : ",?");
                args.add(a.id());
                first = false;
            }
            sql.append(")");
        }
        q.target().ifPresent(target -> {
            sql.append(" AND t.name = ?");
            args.add(target);
        });
    }

    private static void bind(PreparedStatement ps, List<Object> args) throws SQLException {
        for (int i = 0; i < args.size(); i++) {
            Object v = args.get(i);
            if (v instanceof Long l) {
                ps.setLong(i + 1, l);
            } else if (v instanceof Integer n) {
                ps.setInt(i + 1, n);
            } else {
                ps.setString(i + 1, (String) v);
            }
        }
    }

    /** Actor key of the newest place of that block id at that spot, if Block Log has one. */
    public synchronized Optional<String> newestPlacer(String world, int x, int y, int z, String blockId)
            throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement("SELECT a.key FROM log l JOIN actors a ON a.id = l.actor"
                + " WHERE l.world = (SELECT id FROM names WHERE name = ?) AND l.x = ? AND l.z = ? AND l.y = ?"
                + " AND l.action = ? AND l.target = (SELECT id FROM names WHERE name = ?)"
                + " ORDER BY l.time DESC, l.id DESC LIMIT 1")) {
            ps.setString(1, world);
            ps.setInt(2, x);
            ps.setInt(3, z);
            ps.setInt(4, y);
            ps.setString(5, Action.PLACE.id());
            ps.setString(6, blockId);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? Optional.of(rs.getString(1)) : Optional.empty();
            }
        }
    }

    /** A block at a spot, for {@link #newestPlacers}. */
    public record Spot(Position pos, String block) {}

    /**
     * Like {@link #newestPlacer} for many spots in one query: the actor key of the newest place of each spot's
     * block there. Spots with no such place are left out.
     */
    public synchronized Map<Spot, String> newestPlacers(List<Spot> spots) throws SQLException {
        Map<Spot, String> out = new HashMap<>();
        if (spots.isEmpty()) {
            return out;
        }
        try (Statement st = conn.createStatement()) {
            st.execute("CREATE TEMP TABLE IF NOT EXISTS placer_check (k INTEGER NOT NULL, world TEXT NOT NULL,"
                    + " x INTEGER NOT NULL, y INTEGER NOT NULL, z INTEGER NOT NULL, block TEXT NOT NULL)");
        }
        try {
            inTransaction(() -> {
                try (Statement st = conn.createStatement()) {
                    st.executeUpdate("DELETE FROM placer_check");
                }
                try (PreparedStatement ps = conn.prepareStatement(
                        "INSERT INTO placer_check (k, world, x, y, z, block) VALUES (?,?,?,?,?,?)")) {
                    for (int i = 0; i < spots.size(); i++) {
                        Spot sp = spots.get(i);
                        ps.setInt(1, i);
                        ps.setString(2, sp.pos().world());
                        ps.setInt(3, sp.pos().x());
                        ps.setInt(4, sp.pos().y());
                        ps.setInt(5, sp.pos().z());
                        ps.setString(6, sp.block());
                        ps.addBatch();
                    }
                    ps.executeBatch();
                }
                return null;
            });
            try (PreparedStatement ps = conn.prepareStatement("SELECT c.k, (SELECT a.key FROM log l"
                    + " JOIN actors a ON a.id = l.actor WHERE l.world = w.id AND l.x = c.x AND l.z = c.z"
                    + " AND l.y = c.y AND l.action = ? AND l.target = (SELECT id FROM names WHERE name = c.block)"
                    + " ORDER BY l.time DESC, l.id DESC LIMIT 1) FROM placer_check c"
                    + " JOIN names w ON w.name = c.world")) {
                ps.setString(1, Action.PLACE.id());
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        String key = rs.getString(2);
                        if (key != null) {
                            out.put(spots.get(rs.getInt(1)), key);
                        }
                    }
                }
            }
        } finally {
            try (Statement st = conn.createStatement()) {
                st.executeUpdate("DELETE FROM placer_check");
            }
        }
        return out;
    }

    /**
     * Positions of these records where another actor has a newer block or container record (place,
     * break, explosion, put, take) than the newest of these records there. Kills, deaths, commands and
     * rollback summaries don't change a spot, so they don't count. Newer records that were themselves
     * rolled back still count: the block there may still be that actor's. A null {@code exceptActorKey}
     * counts every actor. Runs as one query over a temporary table of the spots.
     */
    public synchronized Set<Position> changedLater(List<StoredRecord> recs, String exceptActorKey)
            throws SQLException {
        // newest of the given records at each spot
        Map<Position, StoredRecord> newest = new LinkedHashMap<>();
        for (StoredRecord s : recs) {
            BlockLogRecord r = s.record();
            newest.merge(new Position(r.world(), r.x(), r.y(), r.z()), s, (a, b) -> isNewer(b, a) ? b : a);
        }
        Map<Position, long[]> after = new LinkedHashMap<>();
        newest.forEach((p, s) -> after.put(p, new long[] {s.record().timeMillis(), s.id()}));
        return changedAfter(after, exceptActorKey);
    }

    /**
     * Those spots where anyone has a block or container record (place, break, explosion, put, take) newer than
     * {@code afterMillis}, for undo: the rollback's own changes are not recorded, so any newer record there is
     * someone else's change.
     */
    public synchronized Set<Position> changedSince(Set<Position> spots, long afterMillis) throws SQLException {
        Map<Position, long[]> after = new LinkedHashMap<>();
        for (Position p : spots) {
            after.put(p, new long[] {afterMillis, Long.MAX_VALUE});
        }
        return changedAfter(after, null);
    }

    /** Spots with a block or container record by another actor after the given time and row id there. */
    private Set<Position> changedAfter(Map<Position, long[]> after, String exceptActorKey) throws SQLException {
        Set<Position> changed = new LinkedHashSet<>();
        if (after.isEmpty()) {
            return changed;
        }
        try (Statement st = conn.createStatement()) {
            st.execute("CREATE TEMP TABLE IF NOT EXISTS changed_check (world TEXT NOT NULL, x INTEGER NOT NULL,"
                    + " y INTEGER NOT NULL, z INTEGER NOT NULL, time INTEGER NOT NULL, id INTEGER NOT NULL)");
        }
        try {
            inTransaction(() -> {
                try (Statement st = conn.createStatement()) {
                    st.executeUpdate("DELETE FROM changed_check");
                }
                try (PreparedStatement ps = conn.prepareStatement(
                        "INSERT INTO changed_check (world, x, y, z, time, id) VALUES (?,?,?,?,?,?)")) {
                    for (Map.Entry<Position, long[]> e : after.entrySet()) {
                        Position p = e.getKey();
                        ps.setString(1, p.world());
                        ps.setInt(2, p.x());
                        ps.setInt(3, p.y());
                        ps.setInt(4, p.z());
                        ps.setLong(5, e.getValue()[0]);
                        ps.setLong(6, e.getValue()[1]);
                        ps.addBatch();
                    }
                    ps.executeBatch();
                }
                return null;
            });
            try (PreparedStatement ps = conn.prepareStatement("SELECT c.world, c.x, c.y, c.z FROM changed_check c"
                    + " JOIN names w ON w.name = c.world WHERE EXISTS (SELECT 1 FROM log l"
                    + " JOIN actors a ON a.id = l.actor WHERE l.world = w.id AND l.x = c.x AND l.z = c.z"
                    + " AND l.y = c.y AND (l.time > c.time OR (l.time = c.time AND l.id > c.id))"
                    + " AND (? IS NULL OR a.key <> ?) AND l.action IN (?,?,?,?,?))")) {
                ps.setString(1, exceptActorKey);
                ps.setString(2, exceptActorKey);
                ps.setString(3, Action.PLACE.id());
                ps.setString(4, Action.BREAK.id());
                ps.setString(5, Action.EXPLOSION.id());
                ps.setString(6, Action.CONTAINER_PUT.id());
                ps.setString(7, Action.CONTAINER_TAKE.id());
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        changed.add(new Position(rs.getString(1), rs.getInt(2), rs.getInt(3), rs.getInt(4)));
                    }
                }
            }
        } finally {
            try (Statement st = conn.createStatement()) {
                st.executeUpdate("DELETE FROM changed_check");
            }
        }
        return changed;
    }

    private static boolean isNewer(StoredRecord a, StoredRecord b) {
        long ta = a.record().timeMillis();
        long tb = b.record().timeMillis();
        return ta > tb || (ta == tb && a.id() > b.id());
    }

    /** Marks these records as undone by that rollback, so they are not rolled back again. */
    public synchronized void markRolledBack(List<Long> ids, long rollbackId) throws SQLException {
        if (ids.isEmpty()) {
            return;
        }
        inTransaction(() -> {
            mark(ids, rollbackId);
            return null;
        });
    }

    /** Same, with no container fingerprints. */
    public synchronized void saveRollbackPart(long rollbackId, List<Snapshot> snapshots, List<Long> ids)
            throws SQLException {
        saveRollbackPart(rollbackId, snapshots, ids, List.of());
    }

    /**
     * Saves part of a running rollback in one transaction: the snapshots of the spots it changed (after any
     * already saved), the marks on the records it applied and the container fingerprints it left (each
     * replacing any saved before for its spot), so a crash never leaves one without the others.
     */
    public synchronized void saveRollbackPart(long rollbackId, List<Snapshot> snapshots, List<Long> ids,
            List<ContentsHash.Check> contents) throws SQLException {
        if (snapshots.isEmpty() && ids.isEmpty() && contents.isEmpty()) {
            return;
        }
        // written through to disk at once: the world is saved next, and after a power cut it must not hold
        // changes whose marks are lost
        synchronousMode("FULL");
        try {
            inTransaction(() -> {
                mark(ids, rollbackId);
                saveContents(rollbackId, contents);
                return insertSnapshots(rollbackId, snapshots);
            }, bytes -> snapshotBytes += bytes);
        } finally {
            synchronousMode("NORMAL");
        }
    }

    private void synchronousMode(String mode) throws SQLException {
        try (Statement st = conn.createStatement()) {
            st.execute("PRAGMA synchronous = " + mode);
        }
    }

    private void saveContents(long rollbackId, List<ContentsHash.Check> contents) throws SQLException {
        if (contents.isEmpty()) {
            return;
        }
        try (PreparedStatement ps = conn.prepareStatement("INSERT OR REPLACE INTO rollback_contents"
                + " (rollback_id, world, x, y, z, before_hash, left_hash) VALUES (?,?,?,?,?,?,?)")) {
            for (ContentsHash.Check c : contents) {
                ps.setLong(1, rollbackId);
                ps.setString(2, c.pos().world());
                ps.setInt(3, c.pos().x());
                ps.setInt(4, c.pos().y());
                ps.setInt(5, c.pos().z());
                ps.setString(6, c.before());
                ps.setString(7, c.left());
                ps.addBatch();
            }
            ps.executeBatch();
        }
    }

    /** That rollback's container fingerprints by spot. */
    public synchronized Map<Position, ContentsHash.Check> contentsChecks(long rollbackId) throws SQLException {
        Map<Position, ContentsHash.Check> out = new LinkedHashMap<>();
        try (PreparedStatement ps = conn.prepareStatement("SELECT world, x, y, z, before_hash, left_hash"
                + " FROM rollback_contents WHERE rollback_id = ?")) {
            ps.setLong(1, rollbackId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    Position p = new Position(rs.getString(1), rs.getInt(2), rs.getInt(3), rs.getInt(4));
                    out.put(p, new ContentsHash.Check(p, rs.getString(5), rs.getString(6)));
                }
            }
        }
        return out;
    }

    private void mark(List<Long> ids, long rollbackId) throws SQLException {
        if (ids.isEmpty()) {
            return;
        }
        try (PreparedStatement ps = conn.prepareStatement("UPDATE log SET rollback_id = ? WHERE id = ?")) {
            for (long id : ids) {
                ps.setLong(1, rollbackId);
                ps.setLong(2, id);
                ps.addBatch();
            }
            ps.executeBatch();
        }
    }

    /** Clears the rolled-back mark that rollback set (after an undo). */
    public synchronized void unmark(long rollbackId) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement("UPDATE log SET rollback_id = 0 WHERE rollback_id = ?")) {
            ps.setLong(1, rollbackId);
            ps.executeUpdate();
        }
    }

    /**
     * Clears that rollback's marks except on records at the given spots, which stay marked so they are not
     * rolled back again (after an undo that left those spots alone).
     */
    public synchronized void unmark(long rollbackId, Set<Position> keepMarked) throws SQLException {
        if (keepMarked.isEmpty()) {
            unmark(rollbackId);
            return;
        }
        List<Long> ids = new ArrayList<>();
        try (PreparedStatement ps = conn.prepareStatement("SELECT l.id, w.name, l.x, l.y, l.z FROM log l"
                + " JOIN names w ON w.id = l.world WHERE l.rollback_id = ?")) {
            ps.setLong(1, rollbackId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    Position p = new Position(rs.getString(2), rs.getInt(3), rs.getInt(4), rs.getInt(5));
                    if (!keepMarked.contains(p)) {
                        ids.add(rs.getLong(1));
                    }
                }
            }
        }
        markRolledBack(ids, 0);
    }

    /** The records that rollback undid, newest first. Payloads are not loaded (always null). */
    public synchronized List<BlockLogRecord> rolledBackBy(long rollbackId) throws SQLException {
        List<BlockLogRecord> out = new ArrayList<>();
        try (PreparedStatement ps = conn.prepareStatement("SELECT " + RECORD_COLUMNS + RECORD_JOINS
                + " WHERE l.rollback_id = ? ORDER BY l.time DESC, l.id DESC")) {
            ps.setLong(1, rollbackId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    out.add(readRecord(rs));
                }
            }
        }
        return out;
    }

    /** The saved contents or item details of that record, or null when none are kept. */
    public synchronized byte[] payload(long logId) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement("SELECT data FROM payloads WHERE log_id = ?")) {
            ps.setLong(1, logId);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getBytes(1) : null;
            }
        }
    }

    /** Bytes of saved contents, item details and undo data together. */
    public synchronized long payloadBytes() {
        return payloadDataBytes + snapshotBytes;
    }

    /** True when undo data alone fills the cap, so no new contents can be kept. */
    public synchronized boolean payloadsFull(long maxBytes) {
        return snapshotBytes >= maxBytes;
    }

    /**
     * Drops the oldest saved contents until everything saved fits in {@code maxBytes}. Undo data is
     * never dropped, so the total can stay above the cap when undo data alone fills it. The records
     * stay and read as "had contents, not kept". Returns how many records lost their contents.
     */
    public synchronized int trimPayloads(long maxBytes) throws SQLException {
        long excess = payloadDataBytes + snapshotBytes - maxBytes;
        if (excess <= 0 || payloadDataBytes == 0) {
            return 0;
        }
        List<Long> ids = new ArrayList<>();
        long freed = 0;
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT log_id, size FROM payloads WHERE size > 0 ORDER BY time, log_id")) {
            try (ResultSet rs = ps.executeQuery()) {
                while (freed < excess && rs.next()) {
                    ids.add(rs.getLong(1));
                    freed += rs.getLong(2);
                }
            }
        }
        if (ids.isEmpty()) {
            return 0;
        }
        long freedBytes = freed;
        inTransaction(() -> {
            try (PreparedStatement ps = conn.prepareStatement(
                    "UPDATE payloads SET data = NULL, size = 0 WHERE log_id = ?")) {
                for (long id : ids) {
                    ps.setLong(1, id);
                    ps.addBatch();
                }
                ps.executeBatch();
            }
            return null;
        }, done -> payloadDataBytes -= freedBytes);
        return ids.size();
    }

    /** Saves a new rollback and returns its id. */
    public synchronized long startRollback(long timeMillis, String staff, String filters, String state)
            throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "INSERT INTO rollbacks (time, actor, filters, state) VALUES (?,?,?,?)")) {
            ps.setLong(1, timeMillis);
            ps.setString(2, staff);
            ps.setString(3, filters);
            ps.setString(4, state);
            ps.executeUpdate();
        }
        return scalar("SELECT last_insert_rowid()");
    }

    public synchronized void setRollbackState(long id, String state) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement("UPDATE rollbacks SET state = ? WHERE id = ?")) {
            ps.setString(1, state);
            ps.setLong(2, id);
            ps.executeUpdate();
        }
    }

    /** The newest {@code n} rollbacks this Minecraft version made, newest first. */
    public synchronized List<RollbackInfo> recentRollbacks(int n) throws SQLException {
        List<RollbackInfo> out = new ArrayList<>();
        if (n <= 0) {
            return out; // SQLite treats a negative LIMIT as "no limit"
        }
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT id, time, actor, filters, state FROM rollbacks WHERE time > ? ORDER BY id DESC LIMIT ?")) {
            ps.setLong(1, movedAtMillis == 0 ? Long.MIN_VALUE : movedAtMillis);
            ps.setInt(2, n);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    out.add(new RollbackInfo(rs.getLong(1), rs.getLong(2), rs.getString(3), rs.getString(4),
                            rs.getString(5)));
                }
            }
        }
        return out;
    }

    /**
     * The newest rollback still saved as "running", or as "undoing", that saved undo data or marked records, if
     * any. While nothing runs, the first is a rollback a crash cut off: the world may have gone back to before
     * some of its marked changes. The second is one whose undo was stopped or cut off. Either way its undo has
     * to finish before anything else is rolled back.
     */
    public synchronized Optional<RollbackInfo> cutOffRollback() throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT id, time, actor, filters, state FROM rollbacks r WHERE state IN ('running', 'undoing')"
                        + " AND (EXISTS (SELECT 1 FROM snapshots s WHERE s.rollback_id = r.id)"
                        + " OR EXISTS (SELECT 1 FROM log l WHERE l.rollback_id = r.id AND l.rollback_id <> 0))"
                        + " ORDER BY id DESC LIMIT 1");
                ResultSet rs = ps.executeQuery()) {
            return rs.next() ? Optional.of(new RollbackInfo(rs.getLong(1), rs.getLong(2), rs.getString(3),
                    rs.getString(4), rs.getString(5))) : Optional.empty();
        }
    }

    /** Inserts snapshots after any already saved for that rollback; returns their data bytes. */
    private long insertSnapshots(long rollbackId, List<Snapshot> snapshots) throws SQLException {
        if (snapshots.isEmpty()) {
            return 0;
        }
        long bytes = 0;
        long seq;
        try (PreparedStatement max = conn.prepareStatement(
                "SELECT COALESCE(MAX(seq), 0) FROM snapshots WHERE rollback_id = ?")) {
            max.setLong(1, rollbackId);
            try (ResultSet rs = max.executeQuery()) {
                seq = rs.next() ? rs.getLong(1) : 0;
            }
        }
        try (PreparedStatement ps = conn.prepareStatement("INSERT INTO snapshots"
                + " (rollback_id, seq, world, x, y, z, state, data) VALUES (?,?,?,?,?,?,?,?)")) {
            for (Snapshot s : snapshots) {
                ps.setLong(1, rollbackId);
                ps.setLong(2, ++seq);
                ps.setString(3, s.pos().world());
                ps.setInt(4, s.pos().x());
                ps.setInt(5, s.pos().y());
                ps.setInt(6, s.pos().z());
                ps.setString(7, s.state());
                if (s.data() == null) {
                    ps.setNull(8, Types.BLOB);
                } else {
                    ps.setBytes(8, s.data());
                    bytes += s.data().length;
                }
                ps.addBatch();
            }
            ps.executeBatch();
        }
        return bytes;
    }

    /** That rollback's snapshots, newest first (the order undo puts them back). */
    public synchronized List<Snapshot> snapshots(long rollbackId) throws SQLException {
        List<Snapshot> out = new ArrayList<>();
        try (PreparedStatement ps = conn.prepareStatement("SELECT world, x, y, z, state, data FROM snapshots"
                + " WHERE rollback_id = ? ORDER BY seq DESC")) {
            ps.setLong(1, rollbackId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    out.add(new Snapshot(new Position(rs.getString(1), rs.getInt(2), rs.getInt(3), rs.getInt(4)),
                            rs.getString(5), rs.getBytes(6)));
                }
            }
        }
        return out;
    }

    /**
     * Forgets all but the newest {@code keep} rollbacks and their snapshots. Records they rolled back
     * stay marked, so they are still never rolled back twice.
     */
    public synchronized void dropOldRollbacks(int keep) throws SQLException {
        String old = "SELECT id FROM rollbacks ORDER BY id DESC LIMIT -1 OFFSET " + Math.max(0, keep);
        inTransaction(() -> {
            long bytes = scalar("SELECT COALESCE(SUM(length(data)), 0) FROM snapshots WHERE rollback_id IN (" + old
                    + ")");
            try (Statement st = conn.createStatement()) {
                st.executeUpdate("DELETE FROM snapshots WHERE rollback_id IN (" + old + ")");
                st.executeUpdate("DELETE FROM rollback_contents WHERE rollback_id IN (" + old + ")");
                st.executeUpdate("DELETE FROM rollbacks WHERE id IN (" + old + ")");
            }
            return bytes;
        }, bytes -> snapshotBytes -= bytes);
    }

    /**
     * Forgets a rollback that was saved but never started (nothing applied, no records marked), so it does not
     * show up as the newest rollback to undo.
     */
    public synchronized void deleteRollback(long id) throws SQLException {
        inTransaction(() -> {
            long bytes = 0;
            try (PreparedStatement sum = conn.prepareStatement(
                    "SELECT COALESCE(SUM(length(data)), 0) FROM snapshots WHERE rollback_id = ?")) {
                sum.setLong(1, id);
                try (ResultSet rs = sum.executeQuery()) {
                    bytes = rs.next() ? rs.getLong(1) : 0;
                }
            }
            for (String sql : List.of("DELETE FROM snapshots WHERE rollback_id = ?",
                    "DELETE FROM rollback_contents WHERE rollback_id = ?", "DELETE FROM rollbacks WHERE id = ?")) {
                try (PreparedStatement ps = conn.prepareStatement(sql)) {
                    ps.setLong(1, id);
                    ps.executeUpdate();
                }
            }
            return bytes;
        }, bytes -> snapshotBytes -= bytes);
    }

    /**
     * Deletes up to {@code maxRows} of the oldest rows older than the cutoff, with their saved
     * contents; returns how many rows went.
     */
    public synchronized int purgeOlderThan(long cutoffMillis, int maxRows) throws SQLException {
        if (maxRows <= 0) {
            return 0; // SQLite treats a negative LIMIT as "no limit"
        }
        // id breaks time ties, so all three statements pick the same rows
        String oldest = "SELECT id FROM log WHERE time < ? ORDER BY time, id LIMIT ?";
        long[] freed = new long[1];
        return inTransaction(() -> {
            try (PreparedStatement sum = conn.prepareStatement(
                    "SELECT COALESCE(SUM(size), 0) FROM payloads WHERE log_id IN (" + oldest + ")")) {
                sum.setLong(1, cutoffMillis);
                sum.setInt(2, maxRows);
                try (ResultSet rs = sum.executeQuery()) {
                    freed[0] = rs.next() ? rs.getLong(1) : 0;
                }
            }
            try (PreparedStatement pay = conn.prepareStatement(
                    "DELETE FROM payloads WHERE log_id IN (" + oldest + ")")) {
                pay.setLong(1, cutoffMillis);
                pay.setInt(2, maxRows);
                pay.executeUpdate();
            }
            try (PreparedStatement ps = conn.prepareStatement("DELETE FROM log WHERE id IN (" + oldest + ")")) {
                ps.setLong(1, cutoffMillis);
                ps.setInt(2, maxRows);
                return ps.executeUpdate();
            }
        }, deleted -> payloadDataBytes -= freed[0]);
    }

    public synchronized long count() throws SQLException {
        return scalar("SELECT COUNT(*) FROM log");
    }

    /** Time of the oldest record, or 0 when the log is empty. */
    public synchronized long oldestMillis() throws SQLException {
        return scalar("SELECT COALESCE(MIN(time), 0) FROM log");
    }

    private long scalar(String sql) throws SQLException {
        try (Statement st = conn.createStatement(); ResultSet rs = st.executeQuery(sql)) {
            return rs.next() ? rs.getLong(1) : 0;
        }
    }

    private static Action actionFor(String id) throws SQLException {
        for (Action a : Action.values()) {
            if (a.id().equals(id)) {
                return a;
            }
        }
        throw new SQLException("Unknown action in the block log database: " + id);
    }

    /** Size of the database file plus its write-ahead log, when present. */
    public long fileSizeBytes() {
        return sizeOf(dbFile) + sizeOf(dbFile.resolveSibling(dbFile.getFileName() + "-wal"));
    }

    private static long sizeOf(Path p) {
        try {
            return Files.exists(p) ? Files.size(p) : 0;
        } catch (IOException e) {
            return 0;
        }
    }

    public synchronized void close() {
        closeQuietly(conn);
    }

    private static void closeQuietly(Connection c) {
        if (c != null) {
            try {
                c.close();
            } catch (SQLException ignored) {
                // closing is best effort
            }
        }
    }
}
