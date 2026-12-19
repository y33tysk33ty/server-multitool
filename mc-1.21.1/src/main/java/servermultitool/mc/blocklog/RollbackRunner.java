package servermultitool.mc.blocklog;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import net.minecraft.commands.arguments.blocks.BlockStateParser;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Clearable;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.DoublePlantBlock;
import net.minecraft.world.level.block.Fallable;
import net.minecraft.world.level.block.PitcherCropBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.event.level.LevelEvent;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.items.IItemHandler;
import net.neoforged.neoforge.items.ItemHandlerHelper;
import net.minecraft.core.registries.BuiltInRegistries;
import servermultitool.ServerMultiTool;
import servermultitool.core.blocklog.Action;
import servermultitool.core.blocklog.Actor;
import servermultitool.core.blocklog.BlockLogRecord;
import servermultitool.core.blocklog.BlockLogStore;
import servermultitool.core.blocklog.BlockLogWriter;
import servermultitool.core.blocklog.ContentsHash;
import servermultitool.core.blocklog.OtherHalf;
import servermultitool.core.blocklog.Position;
import servermultitool.core.blocklog.RollbackPlanner;
import servermultitool.core.blocklog.RollbackProgress;
import servermultitool.core.blocklog.RollbackProgress.StepResult;
import servermultitool.core.blocklog.RollbackProgress.Unsaved;
import servermultitool.core.blocklog.RollbackStep;
import servermultitool.core.blocklog.RollbackStep.AddItems;
import servermultitool.core.blocklog.RollbackStep.RemoveItems;
import servermultitool.core.blocklog.RollbackStep.SetBlock;
import servermultitool.core.blocklog.Snapshot;

/**
 * Applies a rollback plan on the server thread, a little at the end of each server tick (within
 * {@code rollbackMillisPerTick}). Before changing a spot for the first time it takes what the spot held
 * (block state and block entity data) so undo can put it back, and for a container also a fingerprint of
 * what it held and of what the rollback left there, so undo can tell whether unlogged automation moved
 * items since. It never touches the database on the server thread: the rollback is saved as "running" on
 * the Block Log search thread before it starts (its id is given to the runner), new undo data and the
 * marks on applied records are saved there together every few seconds and whenever the world is saved,
 * and at the end (done, stopped or failed) the rest, the final state and the summary record. When a save
 * fails the rollback stops, so it never goes on changing the world without marking what it did.
 *
 * <p>Marks are saved before the world is, on purpose: after a crash a change that was lost but marked is put
 * right by undoing the rollback, while one that was kept but not marked would be repeated (extra items). At
 * the end the changed worlds are written to disk before the final state is saved, so a rollback still saved
 * as "running" after a start is one a crash cut off ({@link BlockLogStore#cutOffRollback}), and a finished
 * one is on disk.
 *
 * <p>Blocks are placed without neighbour updates or drops, and a replaced block's entity is emptied and
 * removed first, so nothing pops, falls or spills. A two-block block (door, tall plant, bed) whose break
 * recorded only one half gets its other half back too. While a batch runs the module stops recording, so
 * the rollback's own changes are not logged as places and breaks. A chest is changed one half at a time
 * (see {@link RollbackContainers#itemHandler}).
 *
 * <p>It also undoes a saved rollback ({@link UndoOf}): then the steps put each spot back to its snapshot, no
 * new undo data is taken and no records are marked; when the undo finishes, the rollback is saved as
 * "undone" and its records are no longer marked (except at spots it left alone), so they can be rolled
 * back again. An undo that stops early leaves the rollback as it was, so undo can simply be run again.
 *
 * <p>Created and owned by {@link BlockLogModule#startRollback} / {@link BlockLogModule#startUndo}; one runs at
 * a time.
 */
public final class RollbackRunner {
    /** The {@code /setblock}-like flags: tell clients, no neighbour shape updates, no drops. */
    private static final int PLACE_FLAGS = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE
            | Block.UPDATE_SUPPRESS_DROPS;
    private static final int KEEP_ROLLBACKS = 5;
    /** From this age a pitcher crop has a top half (the game's own threshold). */
    private static final int PITCHER_TWO_BLOCK_AGE = 3;
    private static final Position CONSOLE_SPOT = new Position("minecraft:overworld", 0, 0, 0);

    /**
     * Who runs the rollback.
     *
     * @param actor the staff member (or console) credited in the summary record
     * @param filters the search filters as typed; saved with the rollback and as the summary's target
     * @param at where the staff member stands, or null from the console
     * @param tell sends a staff-facing line to them (called on the server thread)
     */
    public record Staff(Actor actor, String filters, Position at, Consumer<String> tell) {}

    /**
     * How a rollback ended.
     *
     * @param state {@code done}, {@code stopped} or {@code failed}, as saved with the rollback
     * @param rollbackId the saved rollback, or 0 when it could not be saved (undo will not find it)
     * @param notSaved applied changes whose undo data and rolled-back marks could not be saved
     * @param worldSaved false when the changed worlds could not be written to disk at the end, so a crash before
     *     the next world save could lose changes
     */
    public record Result(RollbackProgress.Counts counts, String state, long elapsedMillis, long rollbackId,
            int notSaved, boolean worldSaved) {}

    /**
     * Undoing a saved rollback.
     *
     * @param rollbackId the rollback being undone
     * @param filters that rollback's filters (the undo summary record's target)
     * @param keepMarked spots left alone at the preview ("skip changed spots"); their records stay marked
     * @param checkAtApply with "skip changed spots": spots not checked at the preview, with the block the
     *     rollback left there; a spot holding another block when the undo gets there is left alone
     * @param checkContents with "skip changed spots": the container fingerprints of the spots to put back; a
     *     container whose items moved since the rollback (and not already put back) is left alone
     */
    public record UndoOf(long rollbackId, String filters, Set<Position> keepMarked,
            Map<Position, String> checkAtApply, Map<Position, ContentsHash.Check> checkContents) {
        public UndoOf {
            keepMarked = Set.copyOf(keepMarked);
            checkAtApply = Map.copyOf(checkAtApply);
            checkContents = Map.copyOf(checkContents);
        }
    }

    /**
     * What one step has done so far: snapshots taken (with the container fingerprint of each spot then) and
     * whether it changed the world yet.
     */
    private static final class StepWork {
        final List<Snapshot> taken = new ArrayList<>();
        final Map<Position, String> contentsBefore = new HashMap<>();
        boolean changed;
    }

    /** How it ended, between {@link #finish} and {@link #close}. */
    private record Ending(String state, RollbackProgress.Counts counts, long elapsed, long now, Set<Position> keep) {}

    private final BlockLogModule module;
    private final MinecraftServer server;
    private final Map<Long, byte[]> payloads;
    private final Staff staff;
    private final Consumer<Result> onDone;
    private final RollbackProgress progress;
    /** Null for a rollback. */
    private final UndoOf undo;
    /**
     * Spots an undo did not put back (changed since, or the step failed); their records stay marked so they
     * are not rolled back on top of what is there. Server thread until {@link #finish}.
     */
    private final Set<Position> notRestored = new LinkedHashSet<>();
    private final Map<String, ServerLevel> levels = new HashMap<>();
    private final Set<String> warned = ConcurrentHashMap.newKeySet();
    private boolean broken;
    private boolean finished;
    /** Set once the end (world save, final state) was handed over; server thread. */
    private boolean closed;
    private Ending ending;
    /** The saved rollback ("running" before the start); 0 for an undo. */
    private final long rollbackId;
    /** Parts whose save failed, tried again (first) with the next save; search thread only. */
    private final List<Unsaved> failedParts = new ArrayList<>();

    /**
     * @param payloads saved contents and item details by record id, fetched off the server thread before
     *     the start; a missing, null or empty entry means "none kept"
     * @param rollbackId for a rollback: its row, saved as "running" before the start; 0 for an undo
     * @param onDone called on the server thread after the end bookkeeping
     */
    RollbackRunner(BlockLogModule module, MinecraftServer server, List<RollbackStep> steps,
            Map<Long, byte[]> payloads, long rollbackId, Staff staff, UndoOf undo, Consumer<Result> onDone) {
        this.module = module;
        this.server = server;
        Map<Long, byte[]> kept = new HashMap<>();
        payloads.forEach((id, data) -> {
            if (id != null && data != null && data.length > 0) {
                kept.put(id, data);
            }
        });
        this.payloads = Map.copyOf(kept);
        this.staff = staff;
        this.onDone = onDone;
        this.undo = undo;
        this.rollbackId = undo == null ? rollbackId : 0;
        this.progress = new RollbackProgress(steps, System::nanoTime);
    }

    @SubscribeEvent
    public void onServerTick(ServerTickEvent.Post e) {
        if (finished) {
            return;
        }
        try {
            module.setApplyingRollback(true);
            try {
                progress.runTick(module.settings().rollbackMillisPerTick(), this::applyAndNote);
            } finally {
                module.setApplyingRollback(false);
            }
            if (undo == null && progress.saveDue()) {
                savePart(progress.takeUnsaved());
            }
            OptionalInt pct = progress.progressLineDue();
            if (pct.isPresent()) {
                staff.tell().accept(module.texts().get(undo == null ? "blocklog.rollback.progress"
                        : "blocklog.undo.progress", pct.getAsInt()));
            }
        } catch (Throwable t) {
            rethrowFatal(t);
            ServerMultiTool.LOGGER.error("Block Log rollback stopped by an unexpected error; what was already"
                    + " changed is kept and can be undone.", t);
            broken = true;
            progress.stop();
        }
        if (progress.done()) {
            module.rollbackEnded(this);
        }
    }

    /**
     * The world is being saved (autosave or stop): saves the rollback's unsaved part too, so a hard kill right
     * after leaves as few applied-but-unmarked changes on disk as possible; server thread.
     */
    @SubscribeEvent
    public void onLevelSave(LevelEvent.Save e) {
        if (finished || undo != null || e.getLevel().isClientSide()) {
            return;
        }
        savePart(progress.takeUnsaved());
    }

    /** Stops after the current step and saves what was done; server thread. Does nothing once ended. */
    public void stop() {
        progress.stop();
        module.rollbackEnded(this);
    }

    /** Queues saving a batch of undo data and marks on the search thread; server thread. */
    private void savePart(Unsaved part) {
        if (part.isEmpty()) {
            return;
        }
        if (!module.submitRollbackSave(() -> {
            if (!writePart(part)) {
                server.execute(this::stopUnsaved);
            }
        })) {
            ServerMultiTool.LOGGER.error("Block Log could not save undo data for {} rollback changes.",
                    part.recordIds().size());
            stopUnsaved();
        }
    }

    /**
     * A save failed: stops the rollback so it does not go on changing the world without marking what it did,
     * and tells staff; server thread.
     */
    private void stopUnsaved() {
        if (finished) {
            return;
        }
        broken = true;
        staff.tell().accept(module.texts().get("blocklog.rollback.saveFailed"));
        stop();
    }

    /**
     * Search thread: saves the parts that failed before and this one, in order; false (keeping what is left
     * for the next try) when a save fails.
     */
    private boolean writePart(Unsaved part) {
        failedParts.add(part);
        return retryFailedParts();
    }

    /** Search thread: saves the parts that failed before, in order; false when one fails again. */
    private boolean retryFailedParts() {
        BlockLogStore store = module.store().orElse(null);
        if (store == null) {
            if (warned.add("save")) {
                ServerMultiTool.LOGGER.error("Block Log is unavailable; could not save undo data for this rollback.");
            }
            return false;
        }
        try {
            while (!failedParts.isEmpty()) {
                Unsaved u = failedParts.get(0);
                store.saveRollbackPart(rollbackId, u.snapshots(), u.recordIds(), u.contents());
                failedParts.remove(0);
            }
            return true;
        } catch (Exception e) {
            if (warned.add("save")) {
                ServerMultiTool.LOGGER.error("Block Log could not save undo data for this rollback.", e);
            }
            return false;
        }
    }

    /** Search thread: applied changes whose undo data and marks are still not saved. */
    private int notSaved() {
        int n = 0;
        for (Unsaved u : failedParts) {
            n += u.recordIds().size();
        }
        return n;
    }

    /**
     * Ends the run (once): saves the rest of the undo data and marks on the search thread and only then, back on
     * the server thread, writes the world and the final state ({@link #close}). That order matters for a crash
     * in between: a change on disk without its mark would be repeated by the next rollback. Called by the
     * module after it unregistered this runner; the module stays busy until {@link #close}.
     */
    void finish() {
        if (finished) {
            return;
        }
        finished = true;
        String state = broken ? "failed" : progress.stopped() ? "stopped" : "done";
        ending = new Ending(state, progress.counts(), progress.elapsedMillis(), module.clock().millis(),
                new LinkedHashSet<>(notRestored));
        Unsaved rest = progress.takeUnsaved();
        if (undo != null || !module.submitRollbackSave(() -> {
            try {
                if (!writePart(rest)) {
                    retryFailedParts();
                }
            } finally {
                server.execute(this::closeUnlessStopping);
            }
        })) {
            closeUnlessStopping();
        }
    }

    /**
     * Leaves {@link #close} to the module stop when the server is stopping: that comes after the stop saved the
     * worlds, so the run is not saved as finished too early. (A stopped server also runs queued tasks on the
     * thread that queued them, here the search thread.)
     */
    private void closeUnlessStopping() {
        if (server.isRunning() && !server.isStopped()) {
            close();
        }
    }

    /**
     * Writes the changed worlds, then queues the final state and the summary; server thread. Does nothing the
     * second time, or while still running. Called directly by a module stop, which can't wait for the queue.
     */
    void close() {
        if (closed || !finished) {
            return;
        }
        closed = true;
        boolean worldSaved = saveWorlds();
        Ending e = ending;
        boolean queued = module.submitRollbackSave(() -> {
            long id;
            int notSaved = 0;
            if (undo == null) {
                if (!failedParts.isEmpty() && !retryFailedParts()) {
                    notSaved = notSaved();
                    ServerMultiTool.LOGGER.error("Block Log could not save undo data for {} rollback changes;"
                            + " undo can't put them back.", notSaved);
                }
                id = end(e.now(), e.state(), e.counts().applied());
            } else {
                id = endUndo(e.now(), e.state(), e.counts().applied(), e.keep());
            }
            Result r = new Result(e.counts(), e.state(), e.elapsed(), id, notSaved, worldSaved);
            server.execute(() -> onDone.accept(r));
        });
        module.rollbackClosed(this);
        if (!queued) {
            ServerMultiTool.LOGGER.warn("Block Log could not save the end of the rollback ({} changes).",
                    e.counts().applied());
            onDone.accept(new Result(e.counts(), e.state(), e.elapsed(), 0, 0, worldSaved));
        }
    }

    /**
     * Writes the changed worlds and the players to disk now, like {@code /save-all flush}, so a crash right after
     * can't take them back to before a rollback or undo that is saved as finished; server thread. The game's own
     * save skips chunks written in the last 10 seconds, so it would not do. Left out while the server is stopping:
     * the stop saves everything itself, and after it (also after a crash in a tick, when the server still says it
     * is running) a closed world would wait forever for its writer. False when a world could not be saved.
     */
    private boolean saveWorlds() {
        if (!server.isRunning() || server.isStopped() || progress.counts().applied() == 0) {
            return true;
        }
        boolean ok = true;
        try {
            server.getPlayerList().saveAll();
            for (ServerLevel level : levels.values()) {
                if (level == null) {
                    continue;
                }
                if (level.noSave()) {
                    ok = false; // /save-off, for example while a backup runs: not ours to override
                    continue;
                }
                level.save(null, true, false);
            }
        } catch (Exception e) {
            ServerMultiTool.LOGGER.error("Could not save the world after a Block Log rollback.", e);
            ok = false;
        }
        return ok;
    }

    /** Search thread: final state, summary record, forgetting old rollbacks; the rollback id or 0. */
    private long end(long now, String state, int applied) {
        BlockLogStore store = module.store().orElse(null);
        long id = rollbackId;
        if (store == null || id == 0) {
            return 0;
        }
        try {
            store.setRollbackState(id, state);
        } catch (Exception first) {
            try {
                store.setRollbackState(id, state); // once more: left "running" it would count as cut off
            } catch (Exception e) {
                ServerMultiTool.LOGGER.error("Block Log could not save the rollback's final state.", e);
            }
        }
        Position at = staff.at() == null ? CONSOLE_SPOT : staff.at();
        BlockLogWriter w = module.writer();
        if (w != null) {
            w.offer(new BlockLogRecord(now, at.world(), at.x(), at.y(), at.z(), staff.actor(), Action.ROLLBACK,
                    staff.filters(), applied, ""));
        }
        try {
            store.dropOldRollbacks(KEEP_ROLLBACKS);
        } catch (Exception e) {
            ServerMultiTool.LOGGER.warn("Block Log could not forget old rollbacks.", e);
        }
        return id;
    }

    /**
     * Search thread, for an undo: once it finished, the rollback is saved as undone and its records are no
     * longer marked (except at spots left alone); the undo summary record is written in any case. Returns the
     * undone rollback's id.
     */
    private long endUndo(long now, String state, int applied, Set<Position> notPutBack) {
        BlockLogStore store = module.store().orElse(null);
        if (store == null) {
            ServerMultiTool.LOGGER.warn("Block Log is unavailable; the undone rollback could not be updated.");
            return undo.rollbackId();
        }
        if (state.equals("done")) {
            Set<Position> keep = new LinkedHashSet<>(undo.keepMarked());
            keep.addAll(notPutBack);
            try {
                store.unmark(undo.rollbackId(), keep);
                store.setRollbackState(undo.rollbackId(), "undone");
            } catch (Exception e) {
                ServerMultiTool.LOGGER.error("Block Log could not save that the rollback was undone.", e);
            }
        }
        Position at = staff.at() == null ? CONSOLE_SPOT : staff.at();
        BlockLogWriter w = module.writer();
        if (w != null) {
            w.offer(new BlockLogRecord(now, at.world(), at.x(), at.y(), at.z(), staff.actor(), Action.UNDO,
                    undo.filters(), applied, ""));
        }
        return undo.rollbackId();
    }

    // ---- applying one step (server thread) ----

    private StepResult applyAndNote(RollbackStep step) {
        StepResult r = apply(step);
        if (undo != null && !r.isApplied()) {
            notRestored.add(step.pos());
        }
        return r;
    }

    private StepResult apply(RollbackStep step) {
        ServerLevel level = level(step.pos().world());
        if (level == null) {
            return StepResult.failed();
        }
        BlockPos pos = new BlockPos(step.pos().x(), step.pos().y(), step.pos().z());
        if (level.isOutsideBuildHeight(pos)) {
            return StepResult.failed();
        }
        StepWork work = new StepWork();
        try {
            level.getChunk(pos.getX() >> 4, pos.getZ() >> 4); // loads it if needed; no ticket is kept
            if (undo != null && changedSince((SetBlock) step, level, pos)) {
                return StepResult.changedSince();
            }
            StepResult r;
            if (step instanceof SetBlock s) {
                r = setBlock(s, level, pos, work);
            } else if (step instanceof AddItems a) {
                r = addItems(a, level, pos, work);
            } else {
                r = removeItems((RemoveItems) step, level, pos, work);
            }
            return noteContents(r, work, step.pos(), level, pos);
        } catch (Throwable t) {
            rethrowFatal(t);
            warn(step.getClass().getSimpleName(), t);
            // once the world changed the spot keeps its undo data and the record counts as rolled back
            return work.changed ? noteContents(StepResult.applied(work.taken).withContentsFailed(), work, step.pos(),
                    level, pos) : StepResult.failed();
        }
    }

    /**
     * For a rollback: adds what the step's spot's container held before (when this step took its snapshot)
     * and holds now, so undo can tell whether something moved items there later.
     */
    private StepResult noteContents(StepResult r, StepWork work, Position p, ServerLevel level, BlockPos pos) {
        if (undo != null || !r.isApplied()) {
            return r;
        }
        try {
            return r.withContents(p, work.contentsBefore.get(p), RollbackContainers.contentsHash(level, pos));
        } catch (Throwable t) {
            rethrowFatal(t);
            warn("container check", t);
            return r;
        }
    }

    /**
     * For an undo with "skip changed spots": the spot was not checked at the preview and now holds neither the
     * block the rollback left nor the block it had before the rollback (already put back by an earlier undo
     * that stopped; then the step just runs again and changes nothing), or its container holds neither what the
     * rollback left nor what it held before (hoppers, pipes or storage mods moved items since).
     */
    private boolean changedSince(SetBlock step, ServerLevel level, BlockPos pos) {
        String expected = undo.checkAtApply().get(step.pos());
        if (expected != null) {
            String now = RollbackPlanner.blockId(BlockStateParser.serialize(level.getBlockState(pos)));
            if (!now.equals(expected) && !now.equals(RollbackPlanner.blockId(step.state()))) {
                return true;
            }
        }
        ContentsHash.Check contents = undo.checkContents().get(step.pos());
        return contents != null && !contents.unchanged(RollbackContainers.contentsHash(level, pos));
    }

    /**
     * Takes what the spot holds before its first change in this rollback; throws when it can't. An undo takes
     * none.
     */
    private void snapshotFirst(StepWork work, Position p, ServerLevel level, BlockPos pos) throws IOException {
        if (undo != null || progress.hasSnapshot(p)) {
            return;
        }
        for (Snapshot s : work.taken) {
            if (s.pos().equals(p)) {
                return;
            }
        }
        BlockState state = level.getBlockState(pos);
        BlockEntity be = state.hasBlockEntity() ? level.getBlockEntity(pos) : null;
        byte[] data = be == null ? null : Nbt.compress(be.saveWithFullMetadata(level.registryAccess()));
        work.contentsBefore.put(p, RollbackContainers.contentsHash(be)); // after the data: it may fill a loot chest
        work.taken.add(new Snapshot(p, BlockStateParser.serialize(state), data));
    }

    private StepResult setBlock(SetBlock s, ServerLevel level, BlockPos pos, StepWork work) throws IOException {
        BlockState target = parseState(s.state());
        if (target == null) {
            return StepResult.failed(); // a block from a mod that is gone
        }
        byte[] payload = payload(s.payloadLogId());
        boolean asRecorded = level.getBlockState(pos).equals(target) && payload == null;
        boolean contentsOk = true;
        if (!asRecorded) {
            place(work, s.pos(), level, pos, target);
            if (payload != null) {
                contentsOk = loadContents(level, pos, target, payload);
            }
        }
        if (undo == null) {
            placeOtherHalf(work, s.pos(), level, target); // an undo puts back each spot from its own snapshot
        }
        StepResult r = StepResult.applied(work.taken);
        return contentsOk ? r : r.withContentsFailed();
    }

    /** Snapshots the spot, empties and removes its old block entity (so nothing spills) and sets the block. */
    private void place(StepWork work, Position p, ServerLevel level, BlockPos pos, BlockState target)
            throws IOException {
        snapshotFirst(work, p, level, pos);
        work.changed = true;
        if (level.getBlockState(pos).hasBlockEntity()) {
            Clearable.tryClear(level.getBlockEntity(pos));
            level.removeBlockEntity(pos);
        }
        level.setBlock(pos, target, PLACE_FLAGS);
        if (target.getBlock() instanceof Fallable) {
            // sand and gravel schedule a fall when placed; the rollback puts them back where they were
            level.getBlockTicks().clearArea(new BoundingBox(pos));
        }
    }

    /**
     * Puts back the other half of a door, tall plant or bed when its spot is free (air, plants, fluid), so
     * the half put back does not pop. A spot holding something solid is left alone.
     */
    private void placeOtherHalf(StepWork work, Position p, ServerLevel level, BlockState target)
            throws IOException {
        if (!isTwoBlock(target)) {
            return;
        }
        Optional<OtherHalf> other = OtherHalf.of(p, BlockStateParser.serialize(target));
        if (other.isEmpty()) {
            return;
        }
        BlockState otherState = parseState(other.get().state());
        Position op = other.get().pos();
        BlockPos opos = new BlockPos(op.x(), op.y(), op.z());
        if (otherState == null || level.isOutsideBuildHeight(opos)) {
            return;
        }
        BlockState there = level.getBlockState(opos);
        if (there.equals(otherState) || !(there.isAir() || there.canBeReplaced())) {
            return;
        }
        place(work, op, level, opos, otherState);
    }

    /**
     * Doors, beds and two-block plants (tall grass, tall seagrass, sunflowers...). A pitcher crop is one block
     * until it is grown enough to have a top.
     */
    private static boolean isTwoBlock(BlockState state) {
        Block b = state.getBlock();
        if (b instanceof PitcherCropBlock) {
            return state.getValue(PitcherCropBlock.AGE) >= PITCHER_TWO_BLOCK_AGE;
        }
        return b instanceof DoorBlock || b instanceof DoublePlantBlock || b instanceof BedBlock;
    }

    private BlockState parseState(String state) {
        try {
            return BlockStateParser.parseForBlock(BuiltInRegistries.BLOCK.asLookup(), state, false).blockState();
        } catch (Exception e) {
            warn("block state", e);
            return null;
        }
    }

    /** Loads saved block entity data into the block just placed; false when it does not fit or fails. */
    private boolean loadContents(ServerLevel level, BlockPos pos, BlockState state, byte[] payload) {
        try {
            BlockEntity be = level.getBlockEntity(pos);
            if (be == null) {
                return false;
            }
            CompoundTag tag = Nbt.decompress(payload);
            ResourceLocation type = BlockEntityType.getKey(be.getType());
            if (tag.contains("id") && (type == null || !type.toString().equals(tag.getString("id")))) {
                return false; // saved for another kind of block entity
            }
            be.loadWithComponents(tag, level.registryAccess()); // ignores the saved x/y/z; the entity keeps this position
            be.setChanged();
            level.sendBlockUpdated(pos, state, state, Block.UPDATE_CLIENTS);
            return true;
        } catch (Throwable t) {
            rethrowFatal(t);
            warn("contents", t);
            return false;
        }
    }

    private StepResult addItems(AddItems a, ServerLevel level, BlockPos pos, StepWork work) throws IOException {
        IItemHandler handler = RollbackContainers.itemHandler(level.getBlockEntity(pos));
        if (handler == null) {
            return StepResult.noContainer();
        }
        ItemStack kind = itemKind(a.itemId(), a.payloadLogId());
        if (kind == null) {
            return StepResult.failed();
        }
        snapshotFirst(work, a.pos(), level, pos);
        work.changed = true;
        int left = a.count();
        int dropped = 0;
        while (left > 0) {
            int n = Math.min(left, Math.max(1, kind.getMaxStackSize()));
            left -= n;
            ItemStack rest = ItemHandlerHelper.insertItemStacked(handler, kind.copyWithCount(n), false);
            if (!rest.isEmpty()) {
                dropped += rest.getCount();
                ItemEntity drop = new ItemEntity(level, pos.getX() + 0.5, pos.getY() + 1.0, pos.getZ() + 0.5, rest);
                drop.setDefaultPickUpDelay();
                level.addFreshEntity(drop);
            }
        }
        return StepResult.applied(work.taken).withItemsDropped(dropped);
    }

    private StepResult removeItems(RemoveItems r, ServerLevel level, BlockPos pos, StepWork work)
            throws IOException {
        IItemHandler handler = RollbackContainers.itemHandler(level.getBlockEntity(pos));
        if (handler == null) {
            return StepResult.noContainer();
        }
        ItemStack kind = itemKind(r.itemId(), r.payloadLogId());
        if (kind == null) {
            return StepResult.failed();
        }
        snapshotFirst(work, r.pos(), level, pos);
        work.changed = true;
        // with no saved details only plain stacks go, so a victim's own enchanted item is never taken
        byte[] details = Nbt.detailsKey(kind, level.registryAccess());
        Item item = kind.getItem();
        int left = r.count();
        for (int slot = 0; slot < handler.getSlots() && left > 0; slot++) {
            ItemStack in = handler.getStackInSlot(slot);
            if (in.isEmpty() || in.getItem() != item || !Arrays.equals(Nbt.detailsKey(in, level.registryAccess()), details)) {
                continue;
            }
            ItemStack out = handler.extractItem(slot, Math.min(left, in.getCount()), false);
            left -= out.getCount();
        }
        return StepResult.applied(work.taken).withItemsMissing(left);
    }

    /** The item with its saved details (count 1), a plain one when none are kept, or null for an unknown item. */
    private ItemStack itemKind(String itemId, long payloadLogId) throws IOException {
        byte[] payload = payload(payloadLogId);
        if (payload != null) {
            ItemStack saved = ItemStack.parseOptional(server.registryAccess(), Nbt.decompress(payload));
            return saved.isEmpty() ? null : saved.copyWithCount(1);
        }
        ResourceLocation key = ResourceLocation.tryParse(itemId);
        if (key == null || !BuiltInRegistries.ITEM.containsKey(key)) {
            return null;
        }
        return new ItemStack(BuiltInRegistries.ITEM.get(key));
    }

    /** Saved bytes for that record, or null when there is none or it was not kept. */
    private byte[] payload(long logId) {
        return logId == 0 ? null : payloads.get(logId);
    }

    private ServerLevel level(String world) {
        return levels.computeIfAbsent(world, w -> {
            for (ServerLevel l : server.getAllLevels()) {
                if (l.dimension().location().toString().equals(w)) {
                    return l;
                }
            }
            return null;
        });
    }

    /** Out of memory and other JVM failures are not swallowed. */
    private static void rethrowFatal(Throwable t) {
        if (t instanceof VirtualMachineError fatal) {
            throw fatal;
        }
    }

    /** Logs the first failure of each kind with its stack trace, then stays quiet for it. */
    private void warn(String kind, Throwable t) {
        if (warned.add(kind)) {
            ServerMultiTool.LOGGER.warn("Block Log rollback: a {} step failed ({}); it is counted and skipped,"
                    + " and further failures of this kind are not logged.", kind, t.getClass().getSimpleName(), t);
        }
    }
}
