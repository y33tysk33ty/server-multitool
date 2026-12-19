package servermultitool.core.blocklog;

import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.IntSupplier;
import java.util.function.LongSupplier;

/**
 * Takes records from the game thread and saves them to the {@link BlockLogStore} on its own
 * thread, in batches. Offering never blocks on the database; when the queue is full the oldest
 * queued records are dropped. After a database error the writer keeps the batch and tries again
 * with growing pauses (1 s doubling up to 1 min, one warning), while new records keep queuing; only
 * when the database stays broken for 10 minutes, or the server is stopping, does it give up for
 * good (one more warning).
 *
 * <p>Before each batch is saved, the writer decides which saved contents and item details are kept
 * ({@link PayloadPolicy}), reading the contents settings fresh for every batch; after it, it drops
 * the oldest saved contents to stay under the size cap.
 */
public final class BlockLogWriter {
    private static final int PURGE_CHUNK = 5_000;
    private static final long DAY_MILLIS = 86_400_000L;
    private static final Duration RETRY_PAUSE = Duration.ofSeconds(1);
    private static final Duration RETRY_FOR = Duration.ofMinutes(10);
    private static final long MAX_PAUSE_NANOS = Duration.ofMinutes(1).toNanos();

    /** One database step that may fail. */
    @FunctionalInterface
    private interface DbStep<T> {
        T run() throws SQLException;
    }

    private final BlockLogStore store;
    private final Clock clock;
    private final int queueCap;
    private final int batchSize;
    private final long flushNanos;
    private final long purgeNanos;
    private final IntSupplier retentionDays;
    private final BooleanSupplier saveContents;
    private final LongSupplier contentsMaxBytes;
    private final Consumer<String> warn;
    private final int purgeChunk;
    private final long retryPauseNanos;
    private final long retryForNanos;
    /** True while a database step keeps failing and is being tried again; writer thread only. */
    private boolean retrying;

    private final ReentrantLock lock = new ReentrantLock();
    private final Condition wake = lock.newCondition();
    private final ArrayDeque<BlockLogRecord> queue = new ArrayDeque<>();
    private long dropped;
    private boolean warnedInBurst;
    private boolean stopping;
    private boolean failed;
    private Thread thread;

    /**
     * @param saveContents whether saved contents and item details are kept at all
     * @param contentsMaxBytes the cap for saved contents, item details and undo data together
     */
    public BlockLogWriter(BlockLogStore store, Clock clock, int queueCap, int batchSize, Duration flushEvery,
            Duration purgeEvery, IntSupplier retentionDays, BooleanSupplier saveContents,
            LongSupplier contentsMaxBytes, Consumer<String> warn) {
        this(store, clock, queueCap, batchSize, flushEvery, purgeEvery, retentionDays, saveContents,
                contentsMaxBytes, warn, PURGE_CHUNK);
    }

    /** As below, with the normal retry timing. */
    BlockLogWriter(BlockLogStore store, Clock clock, int queueCap, int batchSize, Duration flushEvery,
            Duration purgeEvery, IntSupplier retentionDays, BooleanSupplier saveContents,
            LongSupplier contentsMaxBytes, Consumer<String> warn, int purgeChunk) {
        this(store, clock, queueCap, batchSize, flushEvery, purgeEvery, retentionDays, saveContents,
                contentsMaxBytes, warn, purgeChunk, RETRY_PAUSE, RETRY_FOR);
    }

    /**
     * As above, deleting at most {@code purgeChunk} old rows per database call, waiting {@code retryPause}
     * (doubling) between tries after a database error and giving up after {@code retryFor}; for tests.
     */
    BlockLogWriter(BlockLogStore store, Clock clock, int queueCap, int batchSize, Duration flushEvery,
            Duration purgeEvery, IntSupplier retentionDays, BooleanSupplier saveContents,
            LongSupplier contentsMaxBytes, Consumer<String> warn, int purgeChunk, Duration retryPause,
            Duration retryFor) {
        this.retryPauseNanos = Math.max(1, retryPause.toNanos());
        this.retryForNanos = Math.max(0, retryFor.toNanos());
        this.store = store;
        this.clock = clock;
        this.queueCap = Math.max(1, queueCap);
        this.batchSize = Math.max(1, batchSize);
        this.flushNanos = flushEvery.toNanos();
        this.purgeNanos = purgeEvery.toNanos();
        this.retentionDays = retentionDays;
        this.saveContents = saveContents;
        this.contentsMaxBytes = contentsMaxBytes;
        this.warn = warn;
        this.purgeChunk = Math.max(1, purgeChunk);
    }

    public void start() {
        lock.lock();
        try {
            if (thread != null || stopping) {
                return;
            }
            thread = new Thread(this::run, "SMT Block Log writer");
            thread.setDaemon(true);
            thread.start();
        } finally {
            lock.unlock();
        }
    }

    /** Queues one record; false when the writer has stopped or failed. Never blocks on the database. */
    public boolean offer(BlockLogRecord record) {
        return offerAll(List.of(record));
    }

    /** Queues all records (one explosion = one call); false when the writer has stopped or failed. */
    public boolean offerAll(List<BlockLogRecord> records) {
        long droppedByCall = 0;
        boolean warnNow = false;
        lock.lock();
        try {
            if (stopping || failed) {
                return false;
            }
            for (BlockLogRecord r : records) {
                if (queue.size() >= queueCap) {
                    queue.pollFirst();
                    dropped++;
                    droppedByCall++;
                }
                queue.addLast(r);
            }
            if (droppedByCall > 0 && !warnedInBurst) {
                warnedInBurst = true;
                warnNow = true;
            }
            if (queue.size() >= batchSize) {
                wake.signal();
            }
        } finally {
            lock.unlock();
        }
        if (warnNow) {
            warn.accept("Block Log is behind; dropped " + droppedByCall + " oldest records");
        }
        return true;
    }

    /** Stops accepting records, writes what is queued (within the timeout) and stops the thread. Never throws. */
    public void flushAndStop(Duration timeout) {
        Thread t;
        lock.lock();
        try {
            stopping = true;
            t = thread;
            wake.signalAll();
        } finally {
            lock.unlock();
        }
        try {
            if (t != null) {
                t.join(Math.max(1, timeout.toMillis()));
            } else {
                drain();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (RuntimeException e) {
            // stopping must never throw
        }
    }

    public int queued() {
        lock.lock();
        try {
            return queue.size();
        } finally {
            lock.unlock();
        }
    }

    public long dropped() {
        lock.lock();
        try {
            return dropped;
        } finally {
            lock.unlock();
        }
    }

    public boolean failed() {
        lock.lock();
        try {
            return failed;
        } finally {
            lock.unlock();
        }
    }

    private void run() {
        try {
            long nextPurge = System.nanoTime();
            while (true) {
                if (System.nanoTime() - nextPurge >= 0) {
                    purge();
                    nextPurge = System.nanoTime() + purgeNanos;
                }
                boolean last;
                lock.lock();
                try {
                    if (!stopping && queue.size() < batchSize) {
                        wake.awaitNanos(flushNanos);
                    }
                    last = stopping;
                } finally {
                    lock.unlock();
                }
                drain();
                if (last || failed()) {
                    return;
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            fail(e); // an interrupted writer is a stopped writer: offer() must not accept forever
        } catch (RuntimeException e) {
            fail(e);
        }
    }

    /** Writes everything queued now, on the calling thread; for tests. */
    void flushNow() {
        drain();
    }

    /** Runs one purge now, on the calling thread; for tests. */
    void purgeNow() {
        purge();
    }

    /** Writes everything queued, one batch at a time. */
    private void drain() {
        try {
            while (true) {
                List<BlockLogRecord> batch;
                lock.lock();
                try {
                    if (failed) {
                        return;
                    }
                    if (queue.isEmpty()) {
                        warnedInBurst = false;
                        return;
                    }
                    int n = Math.min(batchSize, queue.size());
                    batch = new ArrayList<>(n);
                    for (int i = 0; i < n; i++) {
                        batch.add(queue.pollFirst());
                    }
                } finally {
                    lock.unlock();
                }
                long maxBytes = contentsMaxBytes.getAsLong();
                // the batch stays here until it is saved: a failed try loses nothing
                withRetry(() -> {
                    store.insert(decidePayloads(batch, maxBytes));
                    return null;
                });
                withRetry(() -> store.trimPayloads(maxBytes));
                lock.lock();
                try {
                    if (queue.isEmpty()) {
                        warnedInBurst = false;
                    }
                } finally {
                    lock.unlock();
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            fail(e);
        } catch (SQLException | RuntimeException e) {
            fail(e);
        }
    }

    /**
     * Runs one database step; while it fails it waits (1 s, doubling, at most 1 min) and tries again, for up to
     * the retry time. Gives up at once when the server is stopping. Warns once when the trouble starts and once
     * when saving works again.
     */
    private <T> T withRetry(DbStep<T> step) throws SQLException, InterruptedException {
        long started = System.nanoTime();
        long pause = retryPauseNanos;
        while (true) {
            try {
                T result = step.run();
                if (retrying) {
                    retrying = false;
                    warn.accept("Block Log is saving again after a database problem.");
                }
                return result;
            } catch (SQLException e) {
                if (isStopping() || System.nanoTime() - started >= retryForNanos) {
                    throw e;
                }
                if (!retrying) {
                    retrying = true;
                    warn.accept("Block Log could not save to its database (" + why(e) + "); it keeps the records"
                            + " and is trying again.");
                }
                lock.lock();
                try {
                    if (!stopping) {
                        wake.awaitNanos(pause);
                    }
                } finally {
                    lock.unlock();
                }
                pause = Math.min(pause * 2, MAX_PAUSE_NANOS);
            }
        }
    }

    private static String why(Exception e) {
        return e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
    }

    /** One block at one spot, for the ownership lookup. */
    private record PlacedBlock(String world, int x, int y, int z, String blockId) {}

    /**
     * The batch with each payload kept or not. A payload not kept becomes a zero-length marker ("had
     * contents, not kept"); with contents saving off it is removed with no marker. Ownership lookups
     * are cached for the batch, and place records earlier in the batch count as the newest placer
     * (they are not in the database yet).
     */
    private List<BlockLogRecord> decidePayloads(List<BlockLogRecord> batch, long maxBytes) throws SQLException {
        if (batch.stream().allMatch(r -> r.payload() == null)) {
            return batch;
        }
        boolean save = saveContents.getAsBoolean();
        boolean full = save && store.payloadsFull(maxBytes);
        Map<PlacedBlock, Optional<String>> placers = new HashMap<>();
        List<BlockLogRecord> out = new ArrayList<>(batch.size());
        for (BlockLogRecord r : batch) {
            out.add(decide(r, save, full, placers));
            if (r.action() == Action.PLACE) {
                placers.put(placedBlock(r), Optional.of(r.actor().key()));
            }
        }
        return out;
    }

    private BlockLogRecord decide(BlockLogRecord r, boolean save, boolean full,
            Map<PlacedBlock, Optional<String>> placers) throws SQLException {
        if (r.payload() == null) {
            return r;
        }
        if (!save) {
            return withPayload(r, null);
        }
        if (r.payload().length == 0) {
            return r;
        }
        if (full) {
            return withPayload(r, new byte[0]);
        }
        Optional<String> placer = Optional.empty();
        if (r.payloadRule() == PayloadRule.IF_NOT_OWNER) {
            PlacedBlock spot = placedBlock(r);
            placer = placers.get(spot);
            if (placer == null) {
                placer = store.newestPlacer(spot.world(), spot.x(), spot.y(), spot.z(), spot.blockId());
                placers.put(spot, placer);
            }
        }
        return PayloadPolicy.keep(r.payloadRule(), r.actor().key(), placer) ? r : withPayload(r, new byte[0]);
    }

    /** The block a record is about: for puts and takes the container ({@code detail}), else the target. */
    private static PlacedBlock placedBlock(BlockLogRecord r) {
        boolean container = r.action() == Action.CONTAINER_PUT || r.action() == Action.CONTAINER_TAKE;
        String blockId = container ? r.detail() : r.target();
        return new PlacedBlock(r.world(), r.x(), r.y(), r.z(), blockId);
    }

    private static BlockLogRecord withPayload(BlockLogRecord r, byte[] payload) {
        return new BlockLogRecord(r.timeMillis(), r.world(), r.x(), r.y(), r.z(), r.actor(), r.action(), r.target(),
                r.amount(), r.detail(), r.extra(), payload, r.payloadRule(), r.rollbackId());
    }

    private boolean isStopping() {
        lock.lock();
        try {
            return stopping;
        } finally {
            lock.unlock();
        }
    }

    private void purge() {
        try {
            long cutoff = clock.millis() - retentionDays.getAsInt() * DAY_MILLIS;
            int deleted;
            do {
                deleted = withRetry(() -> store.purgeOlderThan(cutoff, purgeChunk));
                // chunked so the database is never locked for long; new records are saved between chunks so
                // a long purge never lets the queue fill up, and the purge stops between chunks on shutdown
                drain();
            } while (deleted >= purgeChunk && !isStopping() && !failed());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            fail(e);
        } catch (SQLException | RuntimeException e) {
            fail(e);
        }
    }

    private void fail(Exception e) {
        boolean first;
        lock.lock();
        try {
            first = !failed;
            failed = true;
            queue.clear();
        } finally {
            lock.unlock();
        }
        if (first) {
            warn.accept("Block Log stopped recording because the database failed: " + why(e));
        }
    }
}
