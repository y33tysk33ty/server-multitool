package servermultitool.mc.crash;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.dedicated.DedicatedServer;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.event.server.ServerStoppingEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.loading.FMLPaths;
import net.minecraftforge.server.ServerLifecycleHooks;
import servermultitool.ServerMultiTool;
import servermultitool.core.activity.ActivityEntry;
import servermultitool.core.activity.ActivityHistory;
import servermultitool.core.alert.Alert;
import servermultitool.core.alert.Channel;
import servermultitool.core.alert.Severity;
import servermultitool.core.config.SmtSettings;
import servermultitool.core.crash.CrashAttribution;
import servermultitool.core.crash.CrashFiles;
import servermultitool.core.crash.CrashFingerprint;
import servermultitool.core.crash.CrashHistory;
import servermultitool.core.crash.CrashLogs;
import servermultitool.core.crash.CrashNote;
import servermultitool.core.crash.CrashReportText;
import servermultitool.core.crash.CrashSettings;
import servermultitool.core.crash.CrashSettingsParser;
import servermultitool.core.crash.CrashSpot;
import servermultitool.core.crash.FreezeActivity;
import servermultitool.core.crash.FreezeAnalysis;
import servermultitool.core.crash.FreezeFindings;
import servermultitool.core.crash.FreezeWatcherCore;
import servermultitool.core.crash.ModGuess;
import servermultitool.core.crash.QuickCrashCore;
import servermultitool.core.lag.PackageModIndex;
import servermultitool.core.module.ModuleContext;
import servermultitool.core.module.ModuleSettingsParser;
import servermultitool.core.module.SmtModule;
import servermultitool.core.text.Texts;
import servermultitool.mc.lag.LagDetectiveModule;
import servermultitool.mc.lag.TickEventSampler;
import servermultitool.mc.lag.TickProbe;

/**
 * Crash Detective. Armed at {@code ServerAboutToStartEvent} (before the worlds load): looks at how the last run
 * ended, writes the run marker, starts the snapshot writer and installs the crash-time hook. A clean stop removes
 * the marker; a crash leaves it, with its note, for the next start.
 */
public final class CrashDetectiveModule implements SmtModule {
    public static final String ID = CrashReportText.MODULE_ID;
    /** How far from a crash spot a player's recent interaction counts as "nearby". */
    private static final int NEARBY_RADIUS = 16;
    private static final int NEARBY_LIMIT = 10;
    private static final PackageModIndex EMPTY_INDEX = PackageModIndex.of(Map.of());
    /** How long before a freeze a player's interaction with the stuck mod's block still counts as a hint. */
    private static final long FREEZE_ACTIVITY_WINDOW_MILLIS = 5 * 60_000L;

    private final Clock clock = Clock.systemUTC();
    private volatile CrashSettings settings = CrashSettings.DEFAULTS;
    private volatile ModuleContext ctx;
    private volatile PackageModIndex index;
    private volatile List<String> players = List.of();
    private volatile boolean stopped;
    /** Set at ServerStoppingEvent: a slow world save on the way down is not a freeze. */
    private volatile boolean stopping;
    private Path serverDir;
    private CrashFiles files;
    private CrashHistory history;
    private SnapshotWriter writer;
    private FreezeWatcher freezeWatcher;
    private volatile MinecraftServer server;
    private QuickCrashCore quick;
    private PlayerListener playerListener;

    @Override
    public String id() {
        return ID;
    }

    @Override
    public Optional<ModuleSettingsParser<?>> settingsParser() {
        return Optional.of(new CrashSettingsParser());
    }

    @Override
    public void onServerAboutToStart(ModuleContext c) {
        this.ctx = c;
        this.stopped = false;
        this.stopping = false;
        this.settings = crashSettings(c.settings().get());
        this.serverDir = FMLPaths.GAMEDIR.get();
        Path dir = serverDir.resolve("servermultitool").resolve("crash");
        this.files = new CrashFiles(dir, c.texts(), this::warnLine);
        this.history = CrashHistory.load(dir.resolve("history.tsv"), clock, c.texts(), this::warnLine);

        NextStartAnalysis.run(serverDir, files, history, settings, c.texts(), c.reports(), c.alerts(),
                this::warnLine);
        files.writeMarker();

        buildIndexInBackground();
        quick = new QuickCrashCore(c.texts(), () -> settings, clock, QuickCrash.latestFreeze, new Ports());
        QuickCrash.latestFreeze.clear();
        QuickCrash.install(this);

        players = List.of();
        PlayerListener pl = new PlayerListener();
        MinecraftForge.EVENT_BUS.register(pl);
        playerListener = pl;

        long startMillis = clock.millis();
        Texts t = c.texts();
        writer = new SnapshotWriter(dir, t, new SnapshotWriter.Sources(() -> settings, CrashDetectiveModule::tps,
                CrashDetectiveModule::mspt, () -> players, CrashDetectiveModule::hotspot, startMillis),
                this::warnLine, this::infoLine, what -> t.get("crash.log.snapshotFailed", what),
                () -> t.get("crash.log.snapshotRecovered"));
        writer.start();

        startFreezeWatcher(c);
    }

    /**
     * Starts the freeze watcher thread. It ignores everything until the first whole tick has finished (start-up and
     * world loading), and while the server is not running (stopping). Never throws.
     */
    private void startFreezeWatcher(ModuleContext c) {
        try {
            MinecraftServer s = ServerLifecycleHooks.getCurrentServer();
            server = s;
            long watchdog = watchdogMillis(s);
            FreezeWatcherCore core = new FreezeWatcherCore(c.texts(), new FreezePorts(), QuickCrash.latestFreeze,
                    watchdog);
            FreezeWatcher w = new FreezeWatcher(core);
            freezeWatcher = w;
            w.start();
        } catch (Throwable e) {
            warnLine(text("crash.log.freezeWatchFailed", e.getClass().getSimpleName()));
        }
    }

    /**
     * Vanilla's {@code max-tick-time} in ms (0 = watchdog off), read once: from the dedicated server's settings, else
     * from {@code server.properties}. Forge's own tick limits are not the watchdog and are not used.
     */
    private long watchdogMillis(MinecraftServer s) {
        try {
            if (s instanceof DedicatedServer ds) {
                return FreezeActivity.watchdogMillis(ds.getMaxTickLength());
            }
            if (s != null) {
                return 0; // only dedicated servers run the watchdog
            }
        } catch (Throwable ignored) {
            // read the file instead
        }
        return FreezeActivity.watchdogMillis(serverDir.resolve("server.properties"));
    }

    /**
     * The freeze watcher calls this when a freeze recovered, so the next start never reads it as a freeze
     * kill. Never throws.
     */
    public void clearFreezeNote() {
        try {
            CrashFiles f = files;
            if (f != null) {
                f.clearFreezeNote();
            }
        } catch (Throwable ignored) {
            // CrashFiles already warns
        }
    }

    /** A Crash Detective staff line: the console and alerts.log (log channel only). Never throws. */
    void logLine(Severity severity, String line) {
        try {
            if (severity == Severity.INFO) {
                ServerMultiTool.LOGGER.info(line);
            } else {
                ServerMultiTool.LOGGER.warn(line);
            }
        } catch (Throwable ignored) {
            // still try alerts.log
        }
        try {
            ModuleContext c = ctx;
            if (c != null && c.alerts() != null) {
                c.alerts().sendForced(new Alert(ID, severity, line, "", Optional.empty(), List.of(),
                        Optional.empty(), "crash:log"), EnumSet.of(Channel.LOG));
            }
        } catch (Throwable ignored) {
            // the console line is out
        }
    }

    private void warnLine(String line) {
        logLine(Severity.WARNING, line);
    }

    private void infoLine(String line) {
        logLine(Severity.INFO, line);
    }

    private String text(String key, Object... args) {
        ModuleContext c = ctx;
        return c == null || c.texts() == null ? key : c.texts().get(key, args);
    }

    @Override
    public void start(ModuleContext c) {
        // everything is armed in onServerAboutToStart, so start-up crashes are covered
        this.ctx = c;
    }

    @Override
    public void stop() {
        stopped = true;
        QuickCrash.uninstall(this);
        PlayerListener pl = playerListener;
        playerListener = null;
        if (pl != null) {
            try {
                MinecraftForge.EVENT_BUS.unregister(pl);
            } catch (RuntimeException | LinkageError e) {
                warnLine(text("crash.log.unregisterFailed", e.getClass().getSimpleName()));
            }
        }
        FreezeWatcher fw = freezeWatcher;
        freezeWatcher = null;
        if (fw != null) {
            fw.stop();
        }
        SnapshotWriter w = writer;
        writer = null;
        if (w != null) {
            w.stop();
        }
        CrashFiles f = files;
        if (f != null && !crashedThisRun(f)) {
            NextStartAnalysis.cleanStop(f); // a clean stop: no notes (a recovered freeze included), no marker
        }
        QuickCrash.latestFreeze.clear();
    }

    @Override
    public void onSettingsReloaded(SmtSettings s) {
        settings = crashSettings(s);
    }

    /** The crash path; called by {@link QuickCrash} only. Never throws. */
    void quickCrash(Throwable cause, boolean watchdog, Optional<List<String>> categories, long watchdogSeconds) {
        try {
            QuickCrashCore q = quick;
            if (q == null || stopped) {
                return;
            }
            Optional<String> where = Optional.empty();
            Optional<String> nearby = Optional.empty();
            if (!watchdog) {
                try {
                    Optional<CrashSpot> spot = CrashSpot.fromCategories(categories.orElse(null));
                    ModuleContext c = ctx;
                    if (spot.isPresent() && c != null) {
                        where = Optional.of(spot.get().describe(c.texts()));
                        nearby = nearby(c, spot.get());
                    }
                } catch (Throwable ignored) {
                    // no place
                }
            }
            q.onCrash(cause, watchdog, where, nearby, watchdogSeconds);
        } catch (Throwable ignored) {
            // never make a crash worse
        }
    }

    /** True when this run ended in a crash, so the marker must stay for the next start. */
    private boolean crashedThisRun(CrashFiles f) {
        try {
            QuickCrashCore q = quick;
            if (q != null && q.fired()) {
                return true;
            }
            OptionalLong since = f.markerTimeMillis();
            return since.isPresent()
                    && CrashLogs.newestReportSince(serverDir.resolve("crash-reports"), since.getAsLong()).isPresent();
        } catch (Throwable t) {
            return false;
        }
    }

    private static Optional<String> nearby(ModuleContext c, CrashSpot spot) {
        if (spot.dimension().isEmpty()) {
            return Optional.empty();
        }
        ActivityHistory h = c.activity();
        if (h == null) {
            return Optional.empty();
        }
        List<ActivityEntry> found = h.lastInteractionsNear(spot.dimension(), spot.x(), spot.y(), spot.z(),
                NEARBY_RADIUS, NEARBY_LIMIT);
        return QuickCrashCore.nearbyLine(c.texts(), found, System.currentTimeMillis());
    }

    private void buildIndexInBackground() {
        index = null;
        Thread t = new Thread(() -> {
            try {
                Optional<PackageModIndex> built = TickEventSampler.buildModIndex();
                if (built.isEmpty()) {
                    warnLine(text("crash.log.modIndexFailed"));
                }
                if (!stopped) {
                    index = built.orElse(null);
                }
            } catch (Throwable e) {
                // attribution stays "unknown"
            }
        }, "SMT-CrashModIndex");
        t.setDaemon(true);
        t.start();
    }

    private CrashSettings crashSettings(SmtSettings s) {
        try {
            CrashSettings got = s.moduleSettings(ID, CrashSettings.class);
            return got == null ? CrashSettings.DEFAULTS : got;
        } catch (RuntimeException e) {
            return CrashSettings.DEFAULTS;
        }
    }

    private static Double tps() {
        return LagDetectiveModule.current().map(LagDetectiveModule::lastTps).orElse(Double.NaN);
    }

    private static Double mspt() {
        return LagDetectiveModule.current().map(LagDetectiveModule::lastMspt).orElse(Double.NaN);
    }

    private static Optional<String> hotspot() {
        return LagDetectiveModule.current().flatMap(LagDetectiveModule::lastHotspot);
    }

    /** The crash path's view of the world. */
    private final class Ports implements QuickCrashCore.Ports {
        @Override
        public ModGuess attribute(Throwable cause) {
            PackageModIndex idx = index;
            return CrashAttribution.attribute(cause, idx == null ? EMPTY_INDEX : idx, k -> Optional.empty());
        }

        @Override
        public void writeCrashNote(CrashNote note) {
            files.writeCrashNote(note);
        }

        @Override
        public int countWithin(CrashFingerprint fp, Duration window) {
            return history.countWithin(fp, window);
        }

        @Override
        public void record(CrashFingerprint fp) {
            history.record(fp);
        }

        @Override
        public void send(Alert alert, java.util.Set<Channel> channels) {
            ctx.alerts().sendForced(alert, channels);
        }

        @Override
        public boolean flush(Duration limit) {
            return ctx.alerts().flush(limit);
        }
    }

    /** The freeze watcher's view of the world; called from the watcher thread only, reads volatile values. */
    private final class FreezePorts implements FreezeWatcherCore.Ports {
        @Override
        public long nanoTime() {
            return System.nanoTime();
        }

        @Override
        public long lastTickEndNanos() {
            return TickProbe.lastFullTickEndNanos;
        }

        @Override
        public boolean running() {
            MinecraftServer s = server;
            return !stopped && s != null && s.isRunning();
        }

        @Override
        public CrashSettings settings() {
            return settings;
        }

        @Override
        public boolean quiet() {
            if (stopped || stopping) {
                return true;
            }
            QuickCrashCore q = quick;
            if (q != null && q.fired()) {
                return true; // this run crashed (or the watchdog fired): worlds may be saving with running still true
            }
            MinecraftServer s = server;
            return s != null && s.isStopped();
        }

        @Override
        public StackTraceElement[] sampleServerThread() {
            MinecraftServer s = server;
            Thread t = s == null ? null : s.getRunningThread();
            return t == null ? null : t.getStackTrace();
        }

        @Override
        public void sleepMillis(long millis) throws InterruptedException {
            Thread.sleep(millis);
        }

        @Override
        public FreezeFindings analyse(List<StackTraceElement[]> samples, long frozenMillis) {
            PackageModIndex idx = index;
            ModuleContext c = ctx;
            return FreezeAnalysis.analyse(samples, idx == null ? EMPTY_INDEX : idx, k -> Optional.empty(),
                    g -> {
                        ActivityHistory h = c == null ? null : c.activity();
                        if (h == null) {
                            return Optional.empty();
                        }
                        return FreezeActivity.hint(c.texts(), h.snapshot(), g, System.currentTimeMillis(),
                                FREEZE_ACTIVITY_WINDOW_MILLIS);
                    }, frozenMillis);
        }

        @Override
        public long nowMillis() {
            return clock.millis();
        }

        @Override
        public void writeFreezeNote(CrashNote note) {
            if (!stopped && !stopping) { // a clean stop clears the notes; don't leave one behind it
                files.writeFreezeNote(note);
            }
        }

        @Override
        public void clearFreezeNote() {
            CrashDetectiveModule.this.clearFreezeNote();
        }

        @Override
        public void record(CrashFingerprint fp) {
            history.record(fp);
        }

        @Override
        public int countWithin(CrashFingerprint fp, Duration window) {
            return history.countWithin(fp, window);
        }

        @Override
        public void send(Alert alert) {
            ctx.alerts().sendForced(alert);
        }

        @Override
        public boolean flush(Duration limit) {
            return ctx.alerts().flush(limit);
        }
    }

    /** Keeps the online names in a volatile copy-on-write list the snapshot writer can read; notes server stopping. */
    public final class PlayerListener {
        @SubscribeEvent
        public void onLogin(PlayerEvent.PlayerLoggedInEvent e) {
            try {
                String name = e.getEntity().getGameProfile().getName();
                List<String> next = new ArrayList<>(players);
                if (!next.contains(name)) {
                    next.add(name);
                }
                players = List.copyOf(next);
            } catch (RuntimeException ex) {
                // the snapshot just misses a name
            }
        }

        /** The server is going down: from here on, a long pause is the world save, not a freeze. */
        @SubscribeEvent
        public void onStopping(ServerStoppingEvent e) {
            stopping = true;
        }

        @SubscribeEvent
        public void onLogout(PlayerEvent.PlayerLoggedOutEvent e) {
            try {
                String name = e.getEntity().getGameProfile().getName();
                List<String> next = new ArrayList<>(players);
                next.remove(name);
                players = List.copyOf(next);
            } catch (RuntimeException ex) {
                // the snapshot just keeps a name
            }
        }
    }
}
