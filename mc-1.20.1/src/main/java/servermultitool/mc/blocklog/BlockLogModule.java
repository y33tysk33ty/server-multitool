package servermultitool.mc.blocklog;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import net.minecraft.SharedConstants;
import net.minecraft.server.MinecraftServer;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.fml.loading.FMLPaths;
import servermultitool.ServerMultiTool;
import servermultitool.core.blocklog.BlockLogSettings;
import servermultitool.core.blocklog.BlockLogSettingsParser;
import servermultitool.core.blocklog.BlockLogStore;
import servermultitool.core.blocklog.BlockLogWriter;
import servermultitool.core.blocklog.CommandPrivacy;
import servermultitool.core.blocklog.KillPolicy;
import servermultitool.core.blocklog.LastResults;
import servermultitool.core.blocklog.PendingActions;
import servermultitool.core.blocklog.RollbackPlan;
import servermultitool.core.blocklog.RollbackStep;
import servermultitool.core.text.Texts;
import servermultitool.core.config.SmtSettings;
import servermultitool.core.module.ModuleContext;
import servermultitool.core.module.ModuleSettingsParser;
import servermultitool.core.module.SmtModule;

/**
 * Block Log: records who placed and broke blocks, explosions, kills, deaths, commands and container changes
 * into a SQLite database next to the server. Recording only builds small records on the server thread; a background
 * writer saves them. If the database cannot be opened (or later fails), the module stays on but records
 * nothing, and {@link #unavailableReason()} says why.
 */
public final class BlockLogModule implements SmtModule {
    public static final String ID = "block_log";
    private static final int QUEUE_CAP = 200_000;
    private static final int BATCH_SIZE = 2_000;
    private static final Duration FLUSH_EVERY = Duration.ofSeconds(1);
    private static final Duration PURGE_EVERY = Duration.ofHours(1);
    private static final Duration STOP_TIMEOUT = Duration.ofSeconds(3);
    private static final Duration KEEP_RESULTS = Duration.ofMinutes(10);
    private static final Duration LOOKUP_STOP_TIMEOUT = Duration.ofSeconds(2);
    private static final String LOOKUP_THREAD = "SMT Block Log search";
    /** How long a stop waits for a rollback's undo data to be saved before closing the database. */
    private static final Duration ROLLBACK_SAVE_TIMEOUT = Duration.ofSeconds(30);

    private static volatile BlockLogModule current;

    private final Clock clock = Clock.systemUTC();

    private volatile ModuleContext ctx;
    private volatile BlockLogSettings settings = BlockLogSettings.DEFAULTS;
    private volatile CommandPrivacy privacy = new CommandPrivacy(BlockLogSettings.DEFAULTS.privateCommands());
    private volatile KillPolicy killPolicy = new KillPolicy(Set.of(), Set.of());
    private volatile BlockLogStore store;
    private volatile BlockLogWriter writer;
    private volatile String openFailure;
    private volatile ExecutorService lookups;
    private final LastResults lastResults = new LastResults(KEEP_RESULTS.toMillis());
    private BlockLogListener listener;
    private ContainerWatch containerWatch;
    private volatile InspectMode inspect;
    private boolean warnedSettingsFallback;
    /** The rollback being applied; server thread. */
    private RollbackRunner rollback;
    /** True while a rollback batch changes the world, so those changes are not recorded; server thread. */
    private volatile boolean applyingRollback;
    /** Rollback saves handed to the search thread and not yet finished. */
    private final AtomicInteger rollbackSaves = new AtomicInteger();
    /** Previews of rollbacks and undos waiting for staff to confirm. */
    private final PendingActions<Object> pending = new PendingActions<>();
    /**
     * Goes up whenever a rollback or undo starts or ends, so a confirm can tell that its preview was made
     * before another rollback changed which records are rolled back; server thread.
     */
    private long rollbackGeneration;

    /** The running module, for the commands; empty when Block Log is off. */
    public static Optional<BlockLogModule> current() {
        return Optional.ofNullable(current);
    }

    @Override
    public String id() {
        return ID;
    }

    @Override
    public Optional<ModuleSettingsParser<?>> settingsParser() {
        return Optional.of(new BlockLogSettingsParser());
    }

    @Override
    public void start(ModuleContext ctx) {
        this.ctx = ctx;
        applySettings(ctx.settings().get());
        this.openFailure = null;
        Path db = FMLPaths.GAMEDIR.get().resolve("servermultitool/blocklog/blocklog.db");
        try {
            this.store = BlockLogStore.open(db, SharedConstants.getCurrentVersion().getName());
        } catch (Exception | LinkageError e) {
            this.store = null;
            this.writer = null;
            this.openFailure = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            ctx.log().accept(ctx.texts().get("blocklog.log.unavailable", openFailure));
            current = this;
            return;
        }
        try {
            this.writer = new BlockLogWriter(store, clock, QUEUE_CAP, BATCH_SIZE, FLUSH_EVERY, PURGE_EVERY,
                    () -> settings.retentionDays(), () -> settings.saveContents(),
                    () -> settings.contentsMaxBytes(), ctx.log());
            writer.start();
            BlockLogListener l = new BlockLogListener(this, clock);
            this.listener = l;
            MinecraftForge.EVENT_BUS.register(l);
            ContainerWatch cw = new ContainerWatch(this, clock);
            this.containerWatch = cw;
            MinecraftForge.EVENT_BUS.register(cw);
            this.lookups = Executors.newSingleThreadExecutor(r -> {
                Thread t = new Thread(r, LOOKUP_THREAD);
                t.setDaemon(true);
                return t;
            });
            InspectMode im = new InspectMode(this, clock);
            this.inspect = im;
            MinecraftForge.EVENT_BUS.register(im);
        } catch (RuntimeException | Error e) {
            undoStart();
            throw e;
        }
        current = this;
    }

    @Override
    public void stop() {
        if (current == this) {
            current = null;
        }
        undoStart();
    }

    /**
     * Unregisters the listeners, records container screens still open, stops the writer and closes the
     * database, whatever of it was started.
     */
    private void undoStart() {
        RollbackRunner r = rollback;
        if (r != null) {
            r.stop(); // saves what was applied so far, on the search thread (waited for below)
            r.close(); // the server thread won't get back to it
        }
        InspectMode im = inspect;
        inspect = null;
        if (im != null) {
            unregister(im);
            im.clear();
        }
        ExecutorService ex = lookups;
        lookups = null;
        if (ex != null) {
            if (rollbackSaves.get() > 0) {
                ex.shutdown(); // let the queued rollback save run before the database closes
                try {
                    if (!ex.awaitTermination(ROLLBACK_SAVE_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS)) {
                        ServerMultiTool.LOGGER.warn("Block Log rollback undo data still saving after {} s;"
                                + " closing the database anyway.", ROLLBACK_SAVE_TIMEOUT.toSeconds());
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            ex.shutdownNow();
            try {
                if (!ex.awaitTermination(LOOKUP_STOP_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS)) {
                    ServerMultiTool.LOGGER.warn("Block Log search still running after {} s; closing the database"
                            + " anyway.", LOOKUP_STOP_TIMEOUT.toSeconds());
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        lastResults.clear();
        pending.clear();
        BlockLogListener l = listener;
        listener = null;
        unregister(l);
        ContainerWatch cw = containerWatch;
        containerWatch = null;
        if (cw != null) {
            unregister(cw);
            try {
                cw.flushAll();
            } catch (RuntimeException | LinkageError e) {
                ServerMultiTool.LOGGER.warn("Block Log could not record open container screens ({}).",
                        e.getClass().getSimpleName(), e);
            }
        }
        BlockLogWriter w = writer;
        writer = null;
        if (w != null) {
            w.flushAndStop(STOP_TIMEOUT);
        }
        BlockLogStore s = store;
        store = null;
        if (s != null) {
            s.close();
        }
    }

    private static void unregister(Object listener) {
        if (listener == null) {
            return;
        }
        try {
            MinecraftForge.EVENT_BUS.unregister(listener);
        } catch (RuntimeException | LinkageError e) {
            ServerMultiTool.LOGGER.warn("Block Log could not remove its event listener ({}).",
                    e.getClass().getSimpleName(), e);
        }
    }

    @Override
    public void onSettingsReloaded(SmtSettings s) {
        applySettings(s);
    }

    /** The open database for lookups; empty while Block Log is unavailable. */
    public Optional<BlockLogStore> store() {
        return unavailableReason().isPresent() ? Optional.empty() : Optional.ofNullable(store);
    }

    /** Why Block Log records nothing (database could not be opened or a write failed); empty when it works. */
    public Optional<String> unavailableReason() {
        String failure = openFailure;
        if (failure != null) {
            ModuleContext c = ctx;
            return Optional.of(c == null ? failure : c.texts().get("blocklog.unavailable.openFailed", failure));
        }
        BlockLogWriter w = writer;
        if (w != null && w.failed()) {
            ModuleContext c = ctx;
            return Optional.of(c == null ? "write failed" : c.texts().get("blocklog.unavailable.writeFailed"));
        }
        return Optional.empty();
    }

    /** The background writer; null while the database could not be opened. */
    public BlockLogWriter writer() {
        return writer;
    }

    public BlockLogSettings settings() {
        return settings;
    }

    /**
     * Runs a lookup on the Block Log search thread (never the server or writer thread). Returns false when
     * lookups are not running (Block Log unavailable or stopping), in which case nothing was queued.
     */
    boolean submitLookup(Runnable task) {
        ExecutorService ex = lookups;
        if (ex == null) {
            return false;
        }
        try {
            ex.execute(task);
            return true;
        } catch (RejectedExecutionException e) {
            return false;
        }
    }

    /**
     * Starts applying a rollback plan from the next server tick; server thread. False (nothing started) when
     * another rollback is running or Block Log is unavailable.
     *
     * @param payloads saved contents and item details by record id, read off the server thread beforehand
     * @param rollbackId the rollback's row, saved as "running" off the server thread beforehand
     * @param onDone called on the server thread once the rollback ended and was saved
     */
    public boolean startRollback(MinecraftServer server, RollbackPlan plan, Map<Long, byte[]> payloads,
            long rollbackId, RollbackRunner.Staff staff, Consumer<RollbackRunner.Result> onDone) {
        return start(server, plan.steps(), payloads, rollbackId, staff, null, onDone);
    }

    /**
     * Starts undoing a saved rollback from the next server tick; server thread. False (nothing started) when
     * a rollback or undo is running or Block Log is unavailable.
     *
     * @param steps one step per spot, putting it back to its snapshot
     * @param payloads the snapshots' saved block entity data by step payload key
     */
    public boolean startUndo(MinecraftServer server, List<RollbackStep> steps, Map<Long, byte[]> payloads,
            RollbackRunner.UndoOf undo, RollbackRunner.Staff staff, Consumer<RollbackRunner.Result> onDone) {
        return start(server, steps, payloads, 0, staff, undo, onDone);
    }

    private boolean start(MinecraftServer server, List<RollbackStep> steps, Map<Long, byte[]> payloads,
            long rollbackId, RollbackRunner.Staff staff, RollbackRunner.UndoOf undo,
            Consumer<RollbackRunner.Result> onDone) {
        if (rollback != null || lookups == null || store().isEmpty()) {
            return false;
        }
        RollbackRunner r = new RollbackRunner(this, server, steps, payloads, rollbackId, staff, undo, onDone);
        MinecraftForge.EVENT_BUS.register(r);
        rollback = r;
        rollbackGeneration++;
        return true;
    }

    /** Changes whenever a rollback or undo starts or ends; server thread. */
    long rollbackGeneration() {
        return rollbackGeneration;
    }

    /** Previews waiting for staff to confirm. */
    PendingActions<Object> pending() {
        return pending;
    }

    /** The rollback or undo being applied or still being saved, if any (to stop it); server thread. */
    public Optional<RollbackRunner> runningRollback() {
        return Optional.ofNullable(rollback);
    }

    /** The runner is done, stopped or failed: no more ticks, save what it did. Busy until it is saved. */
    void rollbackEnded(RollbackRunner r) {
        if (rollback == r) {
            unregister(r);
        }
        r.finish();
    }

    /** The end of the runner was handed over to the search thread: another one can start. */
    void rollbackClosed(RollbackRunner r) {
        if (rollback == r) {
            rollback = null;
            rollbackGeneration++;
        }
    }

    void setApplyingRollback(boolean on) {
        applyingRollback = on;
    }

    /** Runs a rollback's saving on the search thread, in order; a stop waits for it. False when not queued. */
    boolean submitRollbackSave(Runnable task) {
        rollbackSaves.incrementAndGet();
        boolean queued = submitLookup(() -> {
            try {
                task.run();
            } catch (RuntimeException | Error e) {
                if (e instanceof VirtualMachineError fatal) {
                    throw fatal; // out of memory and other JVM failures are not swallowed
                }
                ServerMultiTool.LOGGER.error("Block Log could not finish saving a rollback.", e);
            } finally {
                rollbackSaves.decrementAndGet();
            }
        });
        if (!queued) {
            rollbackSaves.decrementAndGet();
        }
        return queued;
    }

    /** Each sender's last search or inspect result, for {@code /smt blocklog page}. */
    LastResults lastResults() {
        return lastResults;
    }

    /** Inspect mode; null while Block Log is unavailable. */
    InspectMode inspectMode() {
        return inspect;
    }

    /** Staff-facing texts of the running server. */
    Texts texts() {
        ModuleContext c = ctx;
        return c != null ? c.texts() : Texts.loadDefault();
    }

    Clock clock() {
        return clock;
    }

    public CommandPrivacy privacy() {
        return privacy;
    }

    public KillPolicy killPolicy() {
        return killPolicy;
    }

    /** True while records can be handed to the writer (not while a rollback batch is changing the world). */
    boolean recording() {
        BlockLogWriter w = writer;
        return w != null && !w.failed() && !applyingRollback;
    }

    private void applySettings(SmtSettings s) {
        BlockLogSettings b;
        try {
            b = s.moduleSettings(ID, BlockLogSettings.class);
        } catch (RuntimeException e) {
            b = BlockLogSettings.DEFAULTS;
            ModuleContext c = ctx;
            if (c != null && !warnedSettingsFallback) {
                warnedSettingsFallback = true;
                c.log().accept(c.texts().get("blocklog.log.settingsDefaults"));
            }
        }
        Set<String> ids = new HashSet<>();
        Set<String> tags = new HashSet<>();
        for (String entry : b.alwaysLogKilledEntities()) {
            String e = entry.strip();
            if (e.startsWith("#")) {
                if (e.length() > 1) {
                    tags.add(e.substring(1));
                }
            } else if (!e.isEmpty()) {
                ids.add(e);
            }
        }
        this.privacy = new CommandPrivacy(b.privateCommands());
        this.killPolicy = new KillPolicy(ids, tags);
        this.settings = b;
    }
}
