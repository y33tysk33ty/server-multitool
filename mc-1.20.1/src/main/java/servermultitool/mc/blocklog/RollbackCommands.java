package servermultitool.mc.blocklog;

import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Function;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.GameProfileCache;
import net.minecraft.world.level.block.state.BlockState;
import servermultitool.ServerMultiTool;
import servermultitool.ServerMultiTool.Runtime;
import servermultitool.core.alert.Location;
import servermultitool.core.blocklog.Action;
import servermultitool.core.blocklog.Actor;
import servermultitool.core.blocklog.BlockLogRecord;
import servermultitool.core.blocklog.BlockLogSettings;
import servermultitool.core.blocklog.BlockLogStore;
import servermultitool.core.blocklog.ContentsHash;
import servermultitool.core.blocklog.PendingActions;
import servermultitool.core.blocklog.Position;
import servermultitool.core.blocklog.RollbackInfo;
import servermultitool.core.blocklog.RollbackPlan;
import servermultitool.core.blocklog.RollbackAlerts;
import servermultitool.core.blocklog.RollbackPlanner;
import servermultitool.core.blocklog.RollbackProgress;
import servermultitool.core.blocklog.RollbackStep;
import servermultitool.core.blocklog.SearchParser;
import servermultitool.core.blocklog.SearchQuery;
import servermultitool.core.blocklog.Snapshot;
import servermultitool.core.blocklog.StoredRecord;
import servermultitool.core.blocklog.UndoPlanner;
import servermultitool.core.blocklog.UndoPlanner.UndoPlan;
import servermultitool.core.text.Ago;
import servermultitool.core.text.Texts;
import servermultitool.mc.SmtCommand;
import servermultitool.mc.SmtPermissions;

/**
 * {@code /smt blocklog rollback <filters>|confirm all|confirm skip|cancel|stop} and
 * {@code /smt blocklog undo [confirm all|confirm skip|cancel]}; all need {@code blocklog.rollback}.
 *
 * <p>Nothing changes until staff confirm a preview. The preview's database work (finding the records, who
 * placed what, newer records at the same spots, saved undo data) runs on the Block Log search thread; the
 * preview text, the check of blocks in loaded chunks and the start run on the server thread. Each staff
 * member (the console counts as one) has at most one preview waiting, for five minutes. A confirm is refused
 * when another rollback or undo started or ended since its preview, as the preview may then be out of date.
 */
final class RollbackCommands {
    private static final String ROLLBACK = "rollback";
    private static final String UNDO = "undo";
    private static final String UNDONE = "undone";
    /** An undo of it started and has not finished. */
    private static final String UNDOING = "undoing";
    private static final String RUNNING = "running";
    private static final int UNDOABLE_ROLLBACKS = 5;
    private static final Position CONSOLE_SPOT = new Position("minecraft:overworld", 0, 0, 0);

    /** A rollback preview waiting for confirm. */
    private record PendingRollback(RollbackPlan plan, Set<Position> changed, String filters, long generation) {}

    /**
     * An undo preview waiting for confirm: the plan without the saved block entity data (fetched again at
     * confirm), and how many snapshots it was made from, to check they are the same then.
     */
    private record PendingUndo(UndoPlan plan, RollbackInfo target, int snapshotCount, long generation) {}

    /** Placer lookups per database query, so a big preview lets the writer in between. */
    private static final int PLACERS_PER_QUERY = 5_000;

    private RollbackCommands() {
    }

    static LiteralArgumentBuilder<CommandSourceStack> rollbackNode() {
        return SmtCommand.sub(ROLLBACK, SmtPermissions.BLOCKLOG_ROLLBACK)
                .executes(c -> SmtCommand.guarded(c, (ctx, rt) -> usage(ctx, rt)))
                .then(confirmNode(ROLLBACK))
                .then(SmtCommand.sub("cancel", SmtPermissions.BLOCKLOG_ROLLBACK)
                        .executes(c -> SmtCommand.guarded(c, (ctx, rt) -> cancel(ctx, rt, ROLLBACK))))
                .then(SmtCommand.sub("stop", SmtPermissions.BLOCKLOG_ROLLBACK)
                        .executes(c -> SmtCommand.guarded(c, RollbackCommands::stop)))
                .then(RequiredArgumentBuilder
                        .<CommandSourceStack, String>argument("filters", StringArgumentType.greedyString())
                        .requires(SmtCommand.requires(SmtPermissions.BLOCKLOG_ROLLBACK))
                        .suggests(BlockLogCommands::suggestFilters)
                        .executes(c -> SmtCommand.guarded(c, (ctx, rt) ->
                                previewRollback(ctx, rt, StringArgumentType.getString(ctx, "filters")))));
    }

    static LiteralArgumentBuilder<CommandSourceStack> undoNode() {
        return SmtCommand.sub(UNDO, SmtPermissions.BLOCKLOG_ROLLBACK)
                .executes(c -> SmtCommand.guarded(c, RollbackCommands::previewUndo))
                .then(confirmNode(UNDO))
                .then(SmtCommand.sub("cancel", SmtPermissions.BLOCKLOG_ROLLBACK)
                        .executes(c -> SmtCommand.guarded(c, (ctx, rt) -> cancel(ctx, rt, UNDO))));
    }

    private static LiteralArgumentBuilder<CommandSourceStack> confirmNode(String kind) {
        return SmtCommand.sub("confirm", SmtPermissions.BLOCKLOG_ROLLBACK)
                .then(SmtCommand.sub("all", SmtPermissions.BLOCKLOG_ROLLBACK)
                        .executes(c -> SmtCommand.guarded(c, (ctx, rt) -> confirm(ctx, rt, kind, false))))
                .then(SmtCommand.sub("skip", SmtPermissions.BLOCKLOG_ROLLBACK)
                        .executes(c -> SmtCommand.guarded(c, (ctx, rt) -> confirm(ctx, rt, kind, true))));
    }

    // ---- rollback preview ----

    private static int usage(CommandContext<CommandSourceStack> ctx, Runtime rt) {
        ctx.getSource().sendFailure(Component.literal(rt.texts().get("blocklog.rollback.usage")));
        return 0;
    }

    private static int previewRollback(CommandContext<CommandSourceStack> ctx, Runtime rt, String filters) {
        CommandSourceStack src = ctx.getSource();
        Texts t = rt.texts();
        Optional<BlockLogModule> found = BlockLogCommands.available(src, t);
        if (found.isEmpty()) {
            return 0;
        }
        BlockLogModule m = found.get();
        if (m.runningRollback().isPresent()) {
            src.sendFailure(Component.literal(t.get("blocklog.rollback.busy")));
            return 0;
        }
        Optional<Position> here = here(src);
        MinecraftServer server = src.getServer();
        Map<String, UUID> online = new HashMap<>();
        for (ServerPlayer p : server.getPlayerList().getPlayers()) {
            online.put(p.getGameProfile().getName().toLowerCase(Locale.ROOT), p.getUUID());
        }
        GameProfileCache cache = server.getProfileCache();
        long now = m.clock().millis();
        BlockLogSettings settings = m.settings();
        long generation = m.rollbackGeneration();
        String sender = pendingKey(src);
        String typed = filters.trim();
        SmtCommand.reply(src, t.get("blocklog.rollback.working"));
        boolean queued = m.submitLookup(() -> {
            try {
                SearchParser.Result r = SearchParser.parseRollback(typed, now, here, settings,
                        name -> BlockLogCommands.playerKey(m, online, cache, name));
                if (r instanceof SearchParser.Error e) {
                    fail(server, src, t.get(e.textKey(), e.detail()));
                    return;
                }
                SearchQuery q = ((SearchParser.Ok) r).query();
                Optional<BlockLogStore> store = m.store();
                if (store.isEmpty()) {
                    fail(server, src, BlockLogCommands.unavailableText(t, Optional.of(m)));
                    return;
                }
                BlockLogStore s = store.get();
                Optional<RollbackInfo> cutOff = s.cutOffRollback();
                if (cutOff.isPresent()) {
                    RollbackInfo c = cutOff.get();
                    String key = UNDOING.equals(c.state()) ? "blocklog.rollback.undoNotFinished"
                            : "blocklog.rollback.cutOff";
                    server.execute(() -> src.sendFailure(Component.literal(m.runningRollback().isPresent()
                            ? t.get("blocklog.rollback.busy") : t.get(key, c.staff(), c.filters()))));
                    return;
                }
                int max = settings.rollbackMaxRecords();
                List<StoredRecord> records = s.candidates(q, max + 1);
                if (records.size() > max) {
                    fail(server, src, t.get("blocklog.rollback.tooMany", max));
                    return;
                }
                long beforeMove = s.countBeforeMove(q);
                Map<Long, Optional<String>> placers = placers(s, records);
                Set<Position> changedByRecords = s.changedLater(records, q.actorKey().orElse(null));
                Map<Position, String> left = RollbackPlanner.leftBehind(records);
                RollbackPlan planned = RollbackPlanner.plan(records,
                        rec -> placers.getOrDefault(rec.id(), Optional.empty()), changedByRecords,
                        rec -> itemDetails(s, rec.id()));
                server.execute(() -> {
                    // only reading blocks in loaded chunks needs the server thread
                    Set<Position> changed = new LinkedHashSet<>(changedByRecords);
                    changed.addAll(RollbackPlanner.differing(left, currentBlocks(server)));
                    RollbackPlan plan = changed.size() == changedByRecords.size() ? planned
                            : planned.withChanged(changed);
                    showRollbackPreview(src, t, m, sender, typed, plan, changed, beforeMove, generation);
                });
            } catch (Exception | LinkageError e) {
                failed(server, src, t, e);
            }
        });
        if (!queued) {
            src.sendFailure(Component.literal(BlockLogCommands.unavailableText(t, Optional.of(m))));
            return 0;
        }
        return 1;
    }

    /**
     * Search thread: who placed each broken block and each container taken from, as far as Block Log knows,
     * so the rollback leaves the actor's own things alone.
     */
    private static Map<Long, Optional<String>> placers(BlockLogStore s, List<StoredRecord> records)
            throws Exception {
        Map<Long, BlockLogStore.Spot> spotOf = new HashMap<>();
        Set<BlockLogStore.Spot> spots = new LinkedHashSet<>();
        for (StoredRecord rec : records) {
            BlockLogRecord r = rec.record();
            String block;
            if (r.action() == Action.BREAK) {
                block = r.target();
            } else if (r.action() == Action.CONTAINER_TAKE && !"ender".equals(r.detail())) {
                block = r.detail();
            } else {
                continue;
            }
            BlockLogStore.Spot spot = new BlockLogStore.Spot(new Position(r.world(), r.x(), r.y(), r.z()), block);
            spotOf.put(rec.id(), spot);
            spots.add(spot);
        }
        Map<BlockLogStore.Spot, String> placerOf = new HashMap<>();
        List<BlockLogStore.Spot> all = new ArrayList<>(spots);
        for (int i = 0; i < all.size(); i += PLACERS_PER_QUERY) {
            placerOf.putAll(s.newestPlacers(all.subList(i, Math.min(all.size(), i + PLACERS_PER_QUERY))));
        }
        Map<Long, Optional<String>> out = new HashMap<>();
        spotOf.forEach((id, spot) -> out.put(id, Optional.ofNullable(placerOf.get(spot))));
        return out;
    }

    /** Search thread: the saved item details of a put or take, for cancelling puts against takes. */
    private static Optional<byte[]> itemDetails(BlockLogStore s, long id) {
        try {
            byte[] data = s.payload(id);
            return data == null || data.length == 0 ? Optional.empty() : Optional.of(data);
        } catch (SQLException e) {
            throw new IllegalStateException("Block Log could not read saved item details", e);
        }
    }

    private static void showRollbackPreview(CommandSourceStack src, Texts t, BlockLogModule m, String sender,
            String filters, RollbackPlan plan, Set<Position> changed, long beforeMove, long generation) {
        RollbackPlan.Counts c = plan.counts();
        List<Component> lines = new ArrayList<>();
        if (plan.steps().isEmpty()) {
            m.pending().forget(sender); // an earlier preview would now be confusing to confirm
            if (beforeMove == 0 || c.ownSkipped() > 0 || c.enderSkipped() > 0) {
                lines.add(Component.literal(t.get("blocklog.rollback.nothing")));
            }
            skippedLines(lines, t, c, beforeMove);
            lines.forEach(l -> src.sendSuccess(() -> l, false));
            return;
        }
        m.pending().put(sender, ROLLBACK, new PendingRollback(plan, changed, filters, generation),
                m.clock().millis());
        lines.add(Component.literal(t.get("blocklog.rollback.preview.header", filters)));
        lines.add(Component.literal(t.get("blocklog.rollback.preview.blocks", c.blocksRestored(), c.blocksRemoved())));
        if (c.containers() > 0) {
            lines.add(Component.literal(t.get("blocklog.rollback.preview.items", c.itemsBack(), c.containers())));
        }
        if (c.changedLater() > 0) {
            lines.add(Component.literal(t.get("blocklog.rollback.preview.changedLater", c.changedLater()))
                    .withStyle(ChatFormatting.GOLD));
        }
        if (c.withoutContents() > 0) {
            lines.add(Component.literal(t.get("blocklog.rollback.preview.withoutContents", c.withoutContents())));
        }
        skippedLines(lines, t, c, beforeMove);
        lines.addAll(choices(src, t, ROLLBACK, c.changedLater() > 0));
        lines.forEach(l -> src.sendSuccess(() -> l, false));
    }

    private static void skippedLines(List<Component> lines, Texts t, RollbackPlan.Counts c, long beforeMove) {
        if (beforeMove > 0) {
            lines.add(Component.literal(t.get("blocklog.rollback.beforeMove", beforeMove))
                    .withStyle(ChatFormatting.GOLD));
        }
        if (c.ownSkipped() > 0) {
            lines.add(Component.literal(t.get("blocklog.rollback.preview.ownSkipped", c.ownSkipped())));
        }
        if (c.enderSkipped() > 0) {
            lines.add(Component.literal(t.get("blocklog.rollback.preview.enderSkipped", c.enderSkipped())));
        }
    }

    // ---- undo preview ----

    private static int previewUndo(CommandContext<CommandSourceStack> ctx, Runtime rt) {
        CommandSourceStack src = ctx.getSource();
        Texts t = rt.texts();
        Optional<BlockLogModule> found = BlockLogCommands.available(src, t);
        if (found.isEmpty()) {
            return 0;
        }
        BlockLogModule m = found.get();
        if (m.runningRollback().isPresent()) {
            src.sendFailure(Component.literal(t.get("blocklog.undo.busy")));
            return 0;
        }
        MinecraftServer server = src.getServer();
        long generation = m.rollbackGeneration();
        String sender = pendingKey(src);
        boolean queued = m.submitLookup(() -> {
            try {
                Optional<BlockLogStore> store = m.store();
                if (store.isEmpty()) {
                    fail(server, src, BlockLogCommands.unavailableText(t, Optional.of(m)));
                    return;
                }
                BlockLogStore s = store.get();
                // newest first; one left "running" with no runner was cut off by a server stop and counts as stopped
                RollbackInfo target = null;
                for (RollbackInfo info : s.recentRollbacks(UNDOABLE_ROLLBACKS)) {
                    if (!UNDONE.equals(info.state())) {
                        target = info;
                        break;
                    }
                }
                if (target == null) {
                    fail(server, src, s.hasRollbacksBeforeMove() ? t.get("blocklog.undo.beforeMove")
                            : t.get("blocklog.undo.none", UNDOABLE_ROLLBACKS));
                    return;
                }
                List<Snapshot> snapshots = s.snapshots(target.id());
                List<BlockLogRecord> rolledBack = s.rolledBackBy(target.id());
                Map<Position, String> left = UndoPlanner.leftByRollback(rolledBack);
                Set<Position> spots = new LinkedHashSet<>();
                snapshots.forEach(snap -> spots.add(snap.pos()));
                Set<Position> changedByRecords = s.changedSince(spots, target.timeMillis());
                Map<Position, ContentsHash.Check> contents = s.contentsChecks(target.id());
                RollbackInfo undoing = target;
                server.execute(() -> {
                    UndoPlan plan = UndoPlanner.plan(snapshots, left, currentBlocks(server), changedByRecords,
                            contents, currentContents(server));
                    if (cutOff(undoing)) {
                        plan = plan.afterCrash(changedByRecords);
                    }
                    showUndoPreview(src, t, m, sender, undoing, plan, snapshots.size(), rolledBack.size(),
                            generation);
                });
            } catch (Exception | LinkageError e) {
                failed(server, src, t, e);
            }
        });
        if (!queued) {
            src.sendFailure(Component.literal(BlockLogCommands.unavailableText(t, Optional.of(m))));
            return 0;
        }
        return 1;
    }

    private static void showUndoPreview(CommandSourceStack src, Texts t, BlockLogModule m, String sender,
            RollbackInfo target, UndoPlan plan, int snapshotCount, int records, long generation) {
        long now = m.clock().millis();
        // the waiting preview keeps no block contents; confirm fetches them again
        m.pending().put(sender, UNDO, new PendingUndo(plan.withoutData(), target, snapshotCount, generation), now);
        List<Component> lines = new ArrayList<>();
        lines.add(Component.literal(t.get("blocklog.undo.preview.header", target.staff(),
                Ago.compact(now - target.timeMillis()), stateText(t, target.state()), target.filters())));
        if (plan.steps().isEmpty()) {
            // still worth confirming: it frees the rollback's records and lets older rollbacks be undone
            lines.add(Component.literal(t.get("blocklog.undo.preview.nothingToPutBack", records)));
            lines.addAll(choices(src, t, UNDO, false));
            lines.forEach(l -> src.sendSuccess(() -> l, false));
            return;
        }
        lines.add(Component.literal(t.get("blocklog.undo.preview.spots", plan.steps().size())));
        if (cutOff(target)) {
            lines.add(Component.literal(t.get("blocklog.undo.preview.cutOff")));
        }
        if (!plan.changed().isEmpty()) {
            lines.add(Component.literal(t.get("blocklog.undo.preview.changed", plan.changed().size()))
                    .withStyle(ChatFormatting.GOLD));
        }
        if (!plan.checkAtApply().isEmpty()) {
            lines.add(Component.literal(t.get("blocklog.undo.preview.notLoaded", plan.checkAtApply().size())));
        }
        lines.addAll(choices(src, t, UNDO, !plan.changed().isEmpty()));
        lines.forEach(l -> src.sendSuccess(() -> l, false));
    }

    /** Left "running" with no runner: the server stopped without finishing it. */
    private static boolean cutOff(RollbackInfo info) {
        return RUNNING.equals(info.state());
    }

    private static String stateText(Texts t, String state) {
        return switch (state == null ? "" : state) {
            case "done" -> t.get("blocklog.undo.state.done");
            case "stopped" -> t.get("blocklog.undo.state.stopped");
            case "failed" -> t.get("blocklog.undo.state.failed");
            case UNDOING -> t.get("blocklog.undo.state.undoing");
            default -> t.get("blocklog.undo.state.cutOff"); // "running" with no runner: the server stopped
        };
    }

    // ---- confirm, cancel, stop ----

    private static int confirm(CommandContext<CommandSourceStack> ctx, Runtime rt, String kind, boolean skip) {
        CommandSourceStack src = ctx.getSource();
        Texts t = rt.texts();
        Optional<BlockLogModule> found = BlockLogCommands.available(src, t);
        if (found.isEmpty()) {
            return 0;
        }
        BlockLogModule m = found.get();
        if (m.runningRollback().isPresent()) {
            src.sendFailure(Component.literal(t.get(kind.equals(ROLLBACK) ? "blocklog.rollback.busy"
                    : "blocklog.undo.busy")));
            return 0;
        }
        PendingActions.Taken<Object> taken = m.pending().take(pendingKey(src), kind,
                m.clock().millis());
        if (taken.status() == PendingActions.Status.EXPIRED) {
            src.sendFailure(Component.literal(t.get("blocklog.confirm.expired")));
            return 0;
        }
        if (taken.status() == PendingActions.Status.NONE) {
            src.sendFailure(Component.literal(t.get("blocklog." + kind + ".confirm.none")));
            return 0;
        }
        Staff staff = staff(src);
        if (taken.action() instanceof PendingRollback p) {
            if (p.generation() != m.rollbackGeneration()) {
                src.sendFailure(Component.literal(t.get("blocklog.confirm.stale")));
                return 0;
            }
            RollbackPlan plan = skip ? p.plan().withoutChanged(p.changed()) : p.plan();
            return startRollback(src, t, m, plan, p.filters(), p.generation(), staff);
        }
        PendingUndo p = (PendingUndo) taken.action();
        if (p.generation() != m.rollbackGeneration()) {
            src.sendFailure(Component.literal(t.get("blocklog.confirm.stale")));
            return 0;
        }
        UndoPlan plan = skip ? p.plan().withoutChanged() : p.plan().restoreAll();
        RollbackRunner.UndoOf undo = new RollbackRunner.UndoOf(p.target().id(), p.target().filters(),
                skip ? p.plan().changed() : Set.of(), plan.checkAtApply(), plan.contents());
        return startUndo(src, t, m, plan, undo, p.target(), p.snapshotCount(), p.generation(), staff);
    }

    /** Fetches the snapshots' block contents again on the search thread, then starts on the server thread. */
    private static int startUndo(CommandSourceStack src, Texts t, BlockLogModule m, UndoPlan plan,
            RollbackRunner.UndoOf undo, RollbackInfo target, int snapshotCount, long generation, Staff staff) {
        MinecraftServer server = src.getServer();
        String filters = undo.filters();
        boolean queued = m.submitLookup(() -> {
            try {
                Optional<BlockLogStore> store = m.store();
                if (store.isEmpty()) {
                    fail(server, src, BlockLogCommands.unavailableText(t, Optional.of(m)));
                    return;
                }
                List<Snapshot> snapshots = store.get().snapshots(undo.rollbackId());
                Map<Long, byte[]> data = UndoPlanner.dataFor(snapshots, plan.steps());
                if (!cutOff(target)) {
                    // until it finishes the world is partly undone; a cut-off one keeps saying so instead
                    store.get().setRollbackState(target.id(), UNDOING);
                }
                server.execute(() -> {
                    if (generation != m.rollbackGeneration() || snapshots.size() != snapshotCount) {
                        restoreState(m, target);
                        src.sendFailure(Component.literal(t.get("blocklog.confirm.stale")));
                        return;
                    }
                    boolean started = m.startUndo(server, plan.steps(), data, undo, staff.runner(server, filters),
                            r -> finished(server, t, staff, UNDO, filters, 0, r));
                    if (!started) {
                        restoreState(m, target);
                        src.sendFailure(Component.literal(t.get("blocklog.undo.busy")));
                        return;
                    }
                    SmtCommand.reply(src, t.get("blocklog.undo.started", plan.steps().size()));
                });
            } catch (Exception | LinkageError e) {
                failed(server, src, t, e);
            }
        });
        if (!queued) {
            src.sendFailure(Component.literal(BlockLogCommands.unavailableText(t, Optional.of(m))));
            return 0;
        }
        return 1;
    }

    /**
     * Fetches the saved contents and saves the rollback as "running" on the search thread, then starts on the
     * server thread. When the rollback can't be saved nothing starts; when it then does not start its row is
     * forgotten again.
     */
    private static int startRollback(CommandSourceStack src, Texts t, BlockLogModule m, RollbackPlan plan,
            String filters, long generation, Staff staff) {
        if (plan.steps().isEmpty()) {
            SmtCommand.reply(src, t.get("blocklog.rollback.nothingLeft"));
            return 1;
        }
        Set<Long> ids = new LinkedHashSet<>();
        for (RollbackStep step : plan.steps()) {
            long id = payloadId(step);
            if (id != 0) {
                ids.add(id);
            }
        }
        MinecraftServer server = src.getServer();
        boolean queued = m.submitLookup(() -> {
            try {
                Optional<BlockLogStore> store = m.store();
                if (store.isEmpty()) {
                    fail(server, src, BlockLogCommands.unavailableText(t, Optional.of(m)));
                    return;
                }
                Map<Long, byte[]> payloads = new HashMap<>();
                for (long id : ids) {
                    byte[] data = store.get().payload(id);
                    if (data != null && data.length > 0) {
                        payloads.put(id, data);
                    }
                }
                // contents trimmed to save space since the preview come back without them, as the result says
                int withoutContents = plan.counts().withoutContents() + trimmedSince(plan, payloads);
                long rollbackId;
                try {
                    rollbackId = store.get().startRollback(m.clock().millis(), staff.actor().display(), filters,
                            RUNNING);
                } catch (Exception e) {
                    ServerMultiTool.LOGGER.error("Block Log could not save the rollback, so it was not started.", e);
                    fail(server, src, t.get("blocklog.rollback.notStarted"));
                    return;
                }
                server.execute(() -> {
                    if (generation != m.rollbackGeneration()) {
                        forget(m, rollbackId);
                        src.sendFailure(Component.literal(t.get("blocklog.confirm.stale")));
                        return;
                    }
                    boolean started = m.startRollback(server, plan, payloads, rollbackId,
                            staff.runner(server, filters),
                            r -> finished(server, t, staff, ROLLBACK, filters, withoutContents, r));
                    if (!started) {
                        forget(m, rollbackId);
                        src.sendFailure(Component.literal(t.get("blocklog.rollback.busy")));
                        return;
                    }
                    SmtCommand.reply(src, t.get("blocklog.rollback.started", plan.steps().size()));
                });
            } catch (Exception | LinkageError e) {
                failed(server, src, t, e);
            }
        });
        if (!queued) {
            src.sendFailure(Component.literal(BlockLogCommands.unavailableText(t, Optional.of(m))));
            return 0;
        }
        return 1;
    }

    /** Steps whose contents or item details were kept at the preview but are gone (trimmed) now. */
    private static int trimmedSince(RollbackPlan plan, Map<Long, byte[]> payloads) {
        int n = 0;
        for (RollbackStep step : plan.steps()) {
            long id = payloadId(step);
            if (id != 0 && !payloads.containsKey(id)) {
                n++;
            }
        }
        return n;
    }

    /** Puts a rollback's state back after an undo that did not start; server thread. */
    private static void restoreState(BlockLogModule m, RollbackInfo target) {
        if (m.runningRollback().isPresent()) {
            return; // it may be another staff member's undo of the same rollback
        }
        m.submitLookup(() -> {
            try {
                BlockLogStore s = m.store().orElseThrow();
                // another undo of it may have finished meanwhile
                boolean stillOurs = s.recentRollbacks(UNDOABLE_ROLLBACKS).stream()
                        .anyMatch(i -> i.id() == target.id() && UNDOING.equals(i.state()));
                if (stillOurs) {
                    s.setRollbackState(target.id(), target.state());
                }
            } catch (Exception e) {
                ServerMultiTool.LOGGER.warn("Block Log could not save that an undo did not start ({}).",
                        e.getClass().getSimpleName(), e);
            }
        });
    }

    /** Forgets a rollback row saved for a start that did not happen; server thread. */
    private static void forget(BlockLogModule m, long rollbackId) {
        boolean queued = m.submitLookup(() -> {
            try {
                m.store().orElseThrow().deleteRollback(rollbackId);
            } catch (Exception e) {
                ServerMultiTool.LOGGER.warn("Block Log could not forget a rollback that did not start ({}).",
                        e.getClass().getSimpleName(), e);
            }
        });
        if (!queued) {
            ServerMultiTool.LOGGER.warn("Block Log could not forget a rollback that did not start.");
        }
    }

    private static long payloadId(RollbackStep step) {
        if (step instanceof RollbackStep.SetBlock s) {
            return s.payloadLogId();
        }
        if (step instanceof RollbackStep.AddItems a) {
            return a.payloadLogId();
        }
        return ((RollbackStep.RemoveItems) step).payloadLogId();
    }

    private static int cancel(CommandContext<CommandSourceStack> ctx, Runtime rt, String kind) {
        CommandSourceStack src = ctx.getSource();
        Texts t = rt.texts();
        Optional<BlockLogModule> m = BlockLogCommands.available(src, t);
        if (m.isEmpty()) {
            return 0;
        }
        if (!m.get().pending().cancel(pendingKey(src), kind, m.get().clock().millis())) {
            src.sendFailure(Component.literal(t.get("blocklog.cancel.none")));
            return 0;
        }
        SmtCommand.reply(src, t.get("blocklog.cancel.done"));
        return 1;
    }

    private static int stop(CommandContext<CommandSourceStack> ctx, Runtime rt) {
        CommandSourceStack src = ctx.getSource();
        Texts t = rt.texts();
        Optional<BlockLogModule> m = BlockLogCommands.available(src, t);
        if (m.isEmpty()) {
            return 0;
        }
        Optional<RollbackRunner> running = m.get().runningRollback();
        if (running.isEmpty()) {
            src.sendFailure(Component.literal(t.get("blocklog.rollback.notRunning")));
            return 0;
        }
        running.get().stop();
        SmtCommand.reply(src, t.get("blocklog.rollback.stopping"));
        return 1;
    }

    // ---- the end: result lines, action log, alert ----

    /**
     * Server thread, once a rollback or undo ended and was saved.
     *
     * @param withoutContents for a rollback: steps that come back without their contents or item details (as
     *     the preview said, plus any trimmed since)
     */
    private static void finished(MinecraftServer server, Texts t, Staff staff, String kind, String filters,
            int withoutContents, RollbackRunner.Result r) {
        RollbackProgress.Counts c = r.counts();
        String seconds = String.valueOf(Math.max(0, Math.round(r.elapsedMillis() / 1000.0)));
        List<String> lines = new ArrayList<>();
        String state = switch (r.state()) {
            case "stopped", "failed" -> r.state();
            default -> "done";
        };
        lines.add(t.get("blocklog." + kind + ".result." + state, seconds, c.applied(), c.total()));
        if (c.failed() > 0) {
            lines.add(t.get("blocklog.result.failedSteps", c.failed()));
        }
        if (c.noContainer() > 0) {
            lines.add(t.get("blocklog.result.noContainer", c.noContainer()));
        }
        if (c.contentsFailed() > 0) {
            lines.add(t.get("blocklog.result.contentsFailed", c.contentsFailed()));
        }
        if (withoutContents > 0) {
            lines.add(t.get("blocklog.result.withoutContents", withoutContents));
        }
        if (c.itemsDropped() > 0) {
            lines.add(t.get("blocklog.result.itemsDropped", c.itemsDropped()));
        }
        if (c.itemsMissing() > 0) {
            lines.add(t.get("blocklog.result.itemsMissing", c.itemsMissing()));
        }
        if (c.skippedChanged() > 0) {
            lines.add(t.get("blocklog.result.skippedChanged", c.skippedChanged()));
        }
        if (kind.equals(ROLLBACK) && r.rollbackId() == 0) {
            lines.add(t.get("blocklog.rollback.result.notSaved"));
        } else if (r.notSaved() > 0) {
            lines.add(t.get("blocklog.rollback.result.partNotSaved", r.notSaved()));
        }
        if (!r.worldSaved()) {
            lines.add(t.get("blocklog.result.worldNotSaved"));
        }
        lines.forEach(staff.tell(server));

        Optional<Runtime> rt = ServerMultiTool.runtime();
        if (rt.isEmpty()) {
            return;
        }
        Optional<Location> where = Optional.ofNullable(staff.at())
                .map(p -> new Location(p.world(), p.x(), p.y(), p.z()));
        rt.get().actions().record(staff.actor().display(), kind, where,
                t.get("blocklog.actionLog.details", lines.get(0), filters));
        try {
            rt.get().alerts().sendForced(RollbackAlerts.alert(t, kind.equals(UNDO), staff.actor().display(),
                    c.applied(), filters, state.equals("done"), r.rollbackId(), where));
        } catch (RuntimeException | LinkageError e) {
            ServerMultiTool.LOGGER.warn("Block Log could not send the {} alert ({}).", kind,
                    e.getClass().getSimpleName(), e);
        }
    }

    // ---- shared ----

    /** Restore all / Skip changed spots / Cancel: buttons for players, typed commands for the console. */
    private static List<Component> choices(CommandSourceStack src, Texts t, String kind, boolean anyChanged) {
        List<Component> out = new ArrayList<>();
        String base = "/smt blocklog " + kind + " ";
        if (src.getEntity() instanceof ServerPlayer) {
            MutableComponent row = Component.empty();
            row.append(button(t.get("blocklog.preview.button.all"), ChatFormatting.GREEN, base + "confirm all",
                    t.get("blocklog.preview.hover.all")));
            if (anyChanged) {
                row.append(Component.literal(" "));
                row.append(button(t.get("blocklog.preview.button.skip"), ChatFormatting.YELLOW,
                        base + "confirm skip", t.get("blocklog.preview.hover.skip")));
            }
            row.append(Component.literal(" "));
            row.append(button(t.get("blocklog.preview.button.cancel"), ChatFormatting.RED, base + "cancel",
                    t.get("blocklog.preview.hover.cancel")));
            out.add(row);
        } else {
            out.add(Component.literal(t.get(anyChanged ? "blocklog.preview.typedSkip" : "blocklog.preview.typed",
                    kind)));
        }
        out.add(Component.literal(t.get("blocklog.preview.expires")).withStyle(ChatFormatting.GRAY));
        return out;
    }

    private static MutableComponent button(String label, ChatFormatting color, String command, String hover) {
        return Component.literal(label).withStyle(Style.EMPTY
                .withColor(color)
                .withBold(true)
                .withClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, command))
                .withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT, Component.literal(hover))));
    }

    /**
     * The block id at a spot now, or null when its chunk is not loaded (never loads one); every air is
     * {@code minecraft:air}. Server thread.
     */
    private static Function<Position, String> currentBlocks(MinecraftServer server) {
        Map<String, ServerLevel> levels = new HashMap<>();
        for (ServerLevel l : server.getAllLevels()) {
            levels.put(l.dimension().location().toString(), l);
        }
        return p -> {
            ServerLevel level = levels.get(p.world());
            if (level == null) {
                return null;
            }
            BlockPos pos = new BlockPos(p.x(), p.y(), p.z());
            if (level.isOutsideBuildHeight(pos) || !level.getChunkSource().hasChunk(p.x() >> 4, p.z() >> 4)) {
                return null;
            }
            BlockState state = level.getBlockState(pos);
            return state.isAir() ? "minecraft:air" : BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString();
        };
    }

    /**
     * The container fingerprint at a spot now ({@link ContentsHash#NONE} with no container), or null when its
     * chunk is not loaded (never loads one). Server thread.
     */
    private static Function<Position, String> currentContents(MinecraftServer server) {
        Map<String, ServerLevel> levels = new HashMap<>();
        for (ServerLevel l : server.getAllLevels()) {
            levels.put(l.dimension().location().toString(), l);
        }
        return p -> {
            ServerLevel level = levels.get(p.world());
            if (level == null) {
                return null;
            }
            BlockPos pos = new BlockPos(p.x(), p.y(), p.z());
            if (level.isOutsideBuildHeight(pos) || !level.getChunkSource().hasChunk(p.x() >> 4, p.z() >> 4)) {
                return null;
            }
            return RollbackContainers.contentsHash(level, pos);
        };
    }

    /**
     * Whose preview slot: a player's own, the console's, or one per command block (or other non-player
     * source) by its name, world and position.
     */
    private static String pendingKey(CommandSourceStack src) {
        if (src.getEntity() instanceof ServerPlayer) {
            return BlockLogCommands.senderKey(src);
        }
        if (src.getEntity() != null) {
            return "#entity:" + src.getEntity().getStringUUID();
        }
        if (src.source instanceof MinecraftServer) {
            return BlockLogCommands.senderKey(src);
        }
        BlockPos at = BlockPos.containing(src.getPosition());
        return "#source:" + src.getTextName() + "@" + src.getLevel().dimension().location() + " " + at.getX() + " "
                + at.getY() + " " + at.getZ();
    }

    private static Optional<Position> here(CommandSourceStack src) {
        if (src.getEntity() instanceof ServerPlayer p) {
            return Optional.of(new Position(p.level().dimension().location().toString(),
                    p.blockPosition().getX(), p.blockPosition().getY(), p.blockPosition().getZ()));
        }
        return Optional.empty();
    }

    /** Who confirmed: a player (by id, so lines reach them only while online) or the console. */
    private record Staff(Actor actor, UUID player, Position at, CommandSourceStack console) {
        /** Sends a line to them; server thread. */
        Consumer<String> tell(MinecraftServer server) {
            return line -> {
                if (player == null) {
                    console.sendSuccess(() -> Component.literal(line), false);
                    return;
                }
                ServerPlayer p = server.getPlayerList().getPlayer(player);
                if (p != null) {
                    p.sendSystemMessage(Component.literal(line));
                }
            };
        }

        RollbackRunner.Staff runner(MinecraftServer server, String filters) {
            return new RollbackRunner.Staff(actor, filters, at, tell(server));
        }
    }

    private static Staff staff(CommandSourceStack src) {
        if (src.getEntity() instanceof ServerPlayer p) {
            return new Staff(Actor.player(p.getUUID(), p.getGameProfile().getName()), p.getUUID(),
                    here(src).orElse(CONSOLE_SPOT), null);
        }
        return new Staff(Actor.cause("console"), null, null, src);
    }

    private static void fail(MinecraftServer server, CommandSourceStack src, String text) {
        server.execute(() -> src.sendFailure(Component.literal(text)));
    }

    private static void failed(MinecraftServer server, CommandSourceStack src, Texts t, Throwable e) {
        ServerMultiTool.LOGGER.warn("Block Log rollback preview failed ({}).", e.getClass().getSimpleName(), e);
        fail(server, src, t.get("blocklog.lookup.failed"));
    }
}
