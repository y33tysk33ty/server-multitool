package servermultitool.core.blocklog;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.OptionalInt;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import java.util.function.LongSupplier;

/**
 * Where a running rollback stands: which step is next, which records were applied and what each spot
 * held before (undo data), the numbers for the summary, and when staff get a progress line. Steps run in
 * small batches; {@link #runTick} applies steps until the tick's time budget is used (at least one step
 * per tick, so a rollback always moves on).
 *
 * <p>Only steps that were applied (changed the world, or found it already as recorded) get their records
 * marked. A step that changed nothing because it failed, or because its container is gone, is not, so
 * stopping midway leaves the records of steps never applied untouched.
 *
 * <p>Undo data: only the first snapshot of each spot is kept (undo puts spots back newest first, so the
 * earliest state is what it ends at). Applied record ids and new snapshots wait in an unsaved batch that
 * the caller saves together every few seconds ({@link #saveDue}, {@link #takeUnsaved}), so a crash loses
 * at most the last few seconds. With them go the container fingerprints ({@link ContentsHash.Check}): what
 * each snapshotted spot's container held before the rollback and what it left there, so undo can tell
 * whether unlogged automation moved items since.
 *
 * <p>Not thread-safe; the server thread owns it while it runs.
 */
public final class RollbackProgress {
    private static final long EVERY_NANOS = TimeUnit.SECONDS.toNanos(5);
    /** Applied steps after which the unsaved batch is saved without waiting for the 5 seconds. */
    public static final int SAVE_EVERY_STEPS = 1000;

    /**
     * What applying one step did.
     *
     * @param contents the container fingerprints at the step's spot, or null when not taken
     */
    public record StepResult(boolean isApplied, List<Snapshot> snapshots, boolean contentsFailed, int itemsDropped,
            int itemsMissing, boolean containerGone, boolean isChangedSince, ContentsSeen contents) {

        public StepResult {
            snapshots = List.copyOf(snapshots);
        }

        /**
         * The step was applied; {@code before} is what each spot it changed held just before (none when the
         * spot was already as recorded, or its snapshot was already kept).
         */
        public static StepResult applied(Snapshot... before) {
            return new StepResult(true, List.of(before), false, 0, 0, false, false, null);
        }

        /** Same, from a list. */
        public static StepResult applied(List<Snapshot> before) {
            return new StepResult(true, before, false, 0, 0, false, false, null);
        }

        /** The step could not be applied and nothing changed. */
        public static StepResult failed() {
            return new StepResult(false, List.of(), false, 0, 0, false, false, null);
        }

        /** The container for an item step is gone; nothing changed. */
        public static StepResult noContainer() {
            return new StepResult(false, List.of(), false, 0, 0, true, false, null);
        }

        /** The spot was changed by someone since (found on the way, "skip changed spots"); left alone. */
        public static StepResult changedSince() {
            return new StepResult(false, List.of(), false, 0, 0, false, true, null);
        }

        /** The spot changed but not fully as recorded (contents not loaded, or an error midway). */
        public StepResult withContentsFailed() {
            return new StepResult(isApplied, snapshots, true, itemsDropped, itemsMissing, containerGone,
                    isChangedSince, contents);
        }

        /** Items that did not fit and were dropped on top of the container. */
        public StepResult withItemsDropped(int n) {
            return new StepResult(isApplied, snapshots, contentsFailed, n, itemsMissing, containerGone,
                    isChangedSince, contents);
        }

        /**
         * The container fingerprints at the step's spot: {@code beforeOrNull} as it was just before this step's
         * snapshot was taken (null when the step took none there), {@code left} after the step.
         */
        public StepResult withContents(Position pos, String beforeOrNull, String left) {
            return new StepResult(isApplied, snapshots, contentsFailed, itemsDropped, itemsMissing, containerGone,
                    isChangedSince, new ContentsSeen(pos, beforeOrNull, left));
        }

        /** Items that should have been taken out but were no longer there. */
        public StepResult withItemsMissing(int n) {
            return new StepResult(isApplied, snapshots, contentsFailed, itemsDropped, n, containerGone,
                    isChangedSince, contents);
        }
    }

    /**
     * The numbers for the summary.
     *
     * @param total steps in the plan
     * @param applied steps applied (changed the world, or found it already as recorded)
     * @param failed steps that could not be applied (nothing changed)
     * @param noContainer item steps skipped because the container is gone
     * @param contentsFailed spots changed but not fully as recorded: a block put back whose saved contents
     *     could not be loaded, or a step that failed midway
     * @param itemsDropped items that did not fit and were dropped on top of their container
     * @param itemsMissing items that should have been taken out but were not there
     * @param skippedChanged spots left alone because they were changed since (found on the way)
     */
    public record Counts(int total, int applied, int failed, int noContainer, int contentsFailed, int itemsDropped,
            int itemsMissing, int skippedChanged) {}

    /** Container fingerprints seen by one step; {@code before} is null when the step took no snapshot there. */
    public record ContentsSeen(Position pos, String before, String left) {}

    /**
     * Applied records, new snapshots and changed container fingerprints not saved yet, in the order applied;
     * saved together. A fingerprint replaces any saved earlier for its spot.
     */
    public record Unsaved(List<Snapshot> snapshots, List<Long> recordIds, List<ContentsHash.Check> contents) {
        public Unsaved {
            snapshots = List.copyOf(snapshots);
            recordIds = List.copyOf(recordIds);
            contents = List.copyOf(contents);
        }

        public boolean isEmpty() {
            return snapshots.isEmpty() && recordIds.isEmpty() && contents.isEmpty();
        }
    }

    private final List<RollbackStep> steps;
    private final LongSupplier nanos;
    private final long startNanos;
    private final Set<Position> snapshotted = new HashSet<>();
    /** What containers held before the rollback, by spot; only spots that had one. */
    private final Map<Position, String> contentsBefore = new HashMap<>();
    /** Spots whose fingerprints were noted once, so a later change there is noted too. */
    private final Set<Position> contentsNoted = new HashSet<>();
    private Map<Position, ContentsHash.Check> unsavedContents = new LinkedHashMap<>();
    private List<Long> unsavedIds = new ArrayList<>();
    private List<Snapshot> unsavedSnapshots = new ArrayList<>();
    private int index;
    private boolean stopped;
    private long lastLineNanos;
    private long lastSaveNanos;
    private int applied;
    private int failed;
    private int noContainer;
    private int contentsFailed;
    private int itemsDropped;
    private int itemsMissing;
    private int skippedChanged;

    /** @param nanos a monotonic clock in nanoseconds ({@code System::nanoTime} in the game) */
    public RollbackProgress(List<RollbackStep> steps, LongSupplier nanos) {
        this.steps = List.copyOf(steps);
        this.nanos = nanos;
        this.startNanos = nanos.getAsLong();
        this.lastLineNanos = startNanos;
        this.lastSaveNanos = startNanos;
    }

    /**
     * Applies steps in order until {@code budgetMillis} of this tick are used or the rollback is done or
     * stopped. The budget is checked after each step, so at least one step runs per call.
     */
    public void runTick(long budgetMillis, Function<RollbackStep, StepResult> apply) {
        long budget = TimeUnit.MILLISECONDS.toNanos(Math.max(0, budgetMillis));
        long tickStart = nanos.getAsLong();
        while (!done()) {
            RollbackStep step = steps.get(index++);
            record(step, Objects.requireNonNull(apply.apply(step), "step result"));
            if (nanos.getAsLong() - tickStart >= budget) {
                return;
            }
        }
    }

    private void record(RollbackStep step, StepResult r) {
        if (r.isApplied()) {
            applied++;
            unsavedIds.add(step.recordId());
            for (Snapshot s : r.snapshots()) {
                if (snapshotted.add(s.pos())) {
                    unsavedSnapshots.add(s);
                }
            }
            noteContents(r.contents());
        } else if (r.containerGone()) {
            noContainer++;
        } else if (r.isChangedSince()) {
            skippedChanged++;
        } else {
            failed++;
        }
        if (r.contentsFailed()) contentsFailed++;
        itemsDropped += r.itemsDropped();
        itemsMissing += r.itemsMissing();
    }

    /**
     * Notes what a step left in a container at a spot undo will put back (one with a snapshot). Spots with no
     * container before or after are left out, unless one was noted there before.
     */
    private void noteContents(ContentsSeen seen) {
        if (seen == null || !snapshotted.contains(seen.pos())) {
            return;
        }
        Position pos = seen.pos();
        if (seen.before() != null && !seen.before().equals(ContentsHash.NONE)) {
            contentsBefore.putIfAbsent(pos, seen.before());
        }
        String before = contentsBefore.getOrDefault(pos, ContentsHash.NONE);
        if (before.equals(ContentsHash.NONE) && seen.left().equals(ContentsHash.NONE) && !contentsNoted.contains(pos)) {
            return;
        }
        contentsNoted.add(pos);
        unsavedContents.put(pos, new ContentsHash.Check(pos, before, seen.left()));
    }

    /** True when a snapshot of that spot is already kept, so a step need not take another. */
    public boolean hasSnapshot(Position pos) {
        return snapshotted.contains(pos);
    }

    /** True when the unsaved batch should be saved now: 5 seconds since the last save, or many steps. */
    public boolean saveDue() {
        if (unsavedIds.isEmpty() && unsavedSnapshots.isEmpty() && unsavedContents.isEmpty()) {
            return false;
        }
        return unsavedIds.size() >= SAVE_EVERY_STEPS || nanos.getAsLong() - lastSaveNanos >= EVERY_NANOS;
    }

    /** Hands over the unsaved batch (possibly empty) and starts a new one. */
    public Unsaved takeUnsaved() {
        Unsaved u = new Unsaved(unsavedSnapshots, unsavedIds, List.copyOf(unsavedContents.values()));
        unsavedSnapshots = new ArrayList<>();
        unsavedIds = new ArrayList<>();
        unsavedContents = new LinkedHashMap<>();
        lastSaveNanos = nanos.getAsLong();
        return u;
    }

    /** Stops after the current step; nothing more is applied. */
    public void stop() {
        stopped = true;
    }

    public boolean stopped() {
        return stopped;
    }

    public boolean done() {
        return stopped || index >= steps.size();
    }

    /** Steps tried so far. */
    public int index() {
        return index;
    }

    /** Share of the steps tried so far, 0 to 100 (100 for an empty plan). */
    public int percent() {
        return steps.isEmpty() ? 100 : (int) ((long) index * 100 / steps.size());
    }

    /**
     * The percent to tell staff now, or empty: a line every 5 seconds while a rollback runs, starting 5
     * seconds in (short rollbacks get none). Calling it when a line is due counts that line as sent.
     */
    public OptionalInt progressLineDue() {
        if (done()) {
            return OptionalInt.empty();
        }
        long now = nanos.getAsLong();
        if (now - lastLineNanos < EVERY_NANOS) {
            return OptionalInt.empty();
        }
        lastLineNanos = now;
        return OptionalInt.of(percent());
    }

    public long elapsedMillis() {
        return TimeUnit.NANOSECONDS.toMillis(nanos.getAsLong() - startNanos);
    }

    public Counts counts() {
        return new Counts(steps.size(), applied, failed, noContainer, contentsFailed, itemsDropped, itemsMissing,
                skippedChanged);
    }
}
