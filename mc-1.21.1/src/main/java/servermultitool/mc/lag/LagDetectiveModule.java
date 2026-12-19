package servermultitool.mc.lag;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.ServerTickRateManager;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.ExperienceOrb;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.phys.AABB;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.bus.api.EventPriority;
import net.minecraft.core.registries.BuiltInRegistries;
import net.neoforged.neoforge.server.ServerLifecycleHooks;
import servermultitool.ServerMultiTool;
import servermultitool.mc.InGameAlertSink;
import servermultitool.core.activity.ActivityEntry;
import servermultitool.core.alert.Alert;
import servermultitool.core.alert.Channel;
import servermultitool.core.alert.Severity;
import servermultitool.core.alert.SuggestedFix;
import servermultitool.core.config.SmtSettings;
import servermultitool.core.lag.Findings;
import servermultitool.core.lag.FreshItemGrace;
import servermultitool.core.lag.Growth;
import servermultitool.core.lag.GrowthAnalyzer;
import servermultitool.core.lag.InvestigationState;
import servermultitool.core.lag.LagReport;
import servermultitool.core.lag.LagSettings;
import servermultitool.core.lag.LagTrigger;
import servermultitool.core.lag.MemoryClassifier;
import servermultitool.core.lag.MemoryFinding;
import servermultitool.core.lag.SeverityRule;
import servermultitool.core.lag.Snapshot;
import servermultitool.core.lag.SnapshotHistory;
import servermultitool.core.lag.Subject;
import servermultitool.core.lag.Suspect;
import servermultitool.core.lag.SuspectRanker;
import servermultitool.core.lag.TickDuration;
import servermultitool.core.lag.TickHealth;
import servermultitool.core.lag.TickPace;
import servermultitool.core.lag.TrendDetector;
import servermultitool.core.lag.fix.FixKind;
import servermultitool.core.lag.fix.FixPlanner;
import servermultitool.core.lag.fix.FixTarget;
import servermultitool.core.lag.fix.FixTokens;
import servermultitool.core.lag.fix.ProtectionRules;
import servermultitool.core.module.ModuleContext;
import servermultitool.core.module.ModuleSettingsParser;
import servermultitool.core.module.SmtModule;
import servermultitool.core.text.Texts;
import servermultitool.mixin.ExperienceOrbAccessor;

/**
 * Lag Detective: watches tick health every tick, takes snapshots, starts investigations (on its own or by command)
 * and turns their results into a report, an alert and fix buttons. Everything runs on the server thread from one
 * tick listener; every failure is caught and logged once per site.
 */
public final class LagDetectiveModule implements SmtModule {
    public static final String ID = "lag_detective";
    private static final Duration NEARBY_LOOKBACK = Duration.ofMinutes(20);
    private static final long TRIGGER_CHECK_MILLIS = 1000L;
    /** Longest wait for the fresh count; past it the report uses the newest snapshot. */
    private static final long MAX_COUNT_WAIT_MILLIS = 10_000L;
    private static final String FIX_COMMAND = "/smt fix ";

    private static volatile LagDetectiveModule current;

    private final Clock clock = Clock.systemUTC();
    private final Set<String> failedSites = ConcurrentHashMap.newKeySet();

    private ModuleContext ctx;
    private MinecraftServer server;
    private volatile LagSettings settings;
    private LagSettings applied;
    private TickHealth health;
    private LagTrigger trigger;
    private Investigation investigation;
    private SnapshotCollector snapshots;
    private Optional<SparkBridge> spark = Optional.empty();
    private volatile TickEventSampler baseSampler;
    private volatile FixTokens tokens;
    private Consumer<ServerTickEvent.Post> listener;
    private long lastTriggerCheck;
    /** As of the last tick; server thread only. */
    private TickPace pace = TickPace.NORMAL;
    /** Who asked for the running manual check; server thread only. */
    private CommandSourceStack manualRequester;
    private volatile boolean stopped;
    /**
     * A finished measurement whose report waits for a fresh count of the world (a few ticks), or null; the trigger
     * still counts as running meanwhile, so nothing else starts. Server thread only.
     */
    private Investigation.Result awaitingCount;
    private long awaitingSince;
    private Optional<Snapshot> countBaseline = Optional.empty();
    /** True while the running investigation is a fresh-item re-check (which never defers again); server thread only. */
    private boolean recheckRunning;
    /** True once the "whole-tick timer missing" line was logged; server thread only. */
    private boolean loggedTickFallback;
    /*
     * Published for Crash Detective's snapshot writer, which runs on its own thread: written on the server thread
     * once a second (speed) or when an investigation ends (hotspot), read from anywhere.
     */
    private volatile double publishedTps = Double.NaN;
    private volatile double publishedMspt = Double.NaN;
    private volatile String lastHotspot;

    /** The running module, for the commands; empty when Lag Detective is off. */
    public static Optional<LagDetectiveModule> current() {
        return Optional.ofNullable(current);
    }

    @Override
    public String id() {
        return ID;
    }

    @Override
    public Optional<ModuleSettingsParser<?>> settingsParser() {
        return Optional.of(LagSettings::read);
    }

    @Override
    public void start(ModuleContext ctx) {
        MinecraftServer srv = ServerLifecycleHooks.getCurrentServer();
        if (srv == null) {
            throw new IllegalStateException("no running server");
        }
        this.ctx = ctx;
        this.server = srv;
        this.stopped = false;
        this.settings = lagSettings(ctx.settings().get());
        this.applied = null;
        this.health = new TickHealth(clock);
        this.trigger = new LagTrigger(clock);
        this.investigation = new Investigation();
        this.snapshots = new SnapshotCollector();
        this.spark = SparkBridge.tryCreate();
        this.tokens = new FixTokens(clock, Duration.ofMinutes(settings.fixTokenMinutes()));
        this.lastTriggerCheck = clock.millis();
        buildSamplerInBackground();
        Consumer<ServerTickEvent.Post> l = this::onServerTick;
        NeoForge.EVENT_BUS.addListener(EventPriority.NORMAL, false, ServerTickEvent.Post.class, l);
        listener = l;
        current = this;
    }

    @Override
    public void stop() {
        stopped = true;
        if (current == this) {
            current = null;
        }
        Consumer<ServerTickEvent.Post> l = listener;
        listener = null;
        if (l != null) {
            try {
                NeoForge.EVENT_BUS.unregister(l);
            } catch (RuntimeException | LinkageError e) {
                failed("unregister", e);
            }
        }
        manualRequester = null;
        recheckRunning = false;
        awaitingCount = null;
        try {
            if (investigation != null) {
                investigation.abort();
            } else {
                TickProbe.end();
            }
            if (trigger != null) {
                trigger.finished();
            }
            if (snapshots != null) {
                snapshots.abort();
            }
        } finally {
            TickProbe.freezes.clear();
            TickProbe.refreshFrozen();
            tokens = null;
        }
    }

    @Override
    public void onSettingsReloaded(SmtSettings s) {
        settings = lagSettings(s);
    }

    // ---- what the commands use (server thread) ----

    /**
     * Starts an investigation for a staff member; false when one is already running. {@code requester} gets the
     * result directly when the server turns out healthy (that result goes to no shared channel but the log).
     */
    public boolean startManual(CommandSourceStack requester) {
        if (!trigger.canStartManual() || investigation.isRunning()) {
            return false;
        }
        boolean started = startInvestigation(LagTrigger.Reason.MANUAL, false);
        if (started) {
            trigger.cancelRecheck(); // staff get this result; a queued automatic re-check would only repeat it
            manualRequester = requester;
        }
        return started;
    }

    public int investigationSeconds() {
        return settings.investigationSeconds();
    }

    public Optional<InvestigationState.Running> running() {
        return investigation.running();
    }

    /** TPS shown to staff: spark's 10-second number when spark is there, the game's own otherwise. */
    public double tpsNow() {
        OptionalDouble fromSpark = spark.map(SparkBridge::tps10s).orElse(OptionalDouble.empty());
        return fromSpark.isPresent() ? Math.min(health.rate(), fromSpark.getAsDouble()) : health.currentTps();
    }

    public double msptNow() {
        OptionalDouble fromSpark = spark.map(SparkBridge::mspt10s).orElse(OptionalDouble.empty());
        return fromSpark.isPresent() ? fromSpark.getAsDouble() : health.currentMspt();
    }

    public boolean sparkPresent() {
        return spark.isPresent();
    }

    public boolean trendSpotted() {
        LagSettings s = settings;
        return TrendDetector.detect(health.buckets(), s).isPresent();
    }

    /** TPS as of the last second; NaN before the first. Safe from any thread. */
    public double lastTps() {
        return publishedTps;
    }

    /** MSPT as of the last second; NaN before the first. Safe from any thread. */
    public double lastMspt() {
        return publishedMspt;
    }

    /** The biggest lag cost the last finished investigation found, in plain words. Safe from any thread. */
    public Optional<String> lastHotspot() {
        return Optional.ofNullable(lastHotspot);
    }

    /** The newest snapshots, oldest first (for Crash Detective in 0.0.3). */
    public List<Snapshot> latestSnapshots() {
        return snapshots.latest();
    }

    /** The live fix tokens; null once the module stopped. */
    public FixTokens fixTokens() {
        return tokens;
    }

    /** A fix executor with the current cull and protection settings. */
    public FixExecutor fixExecutor() {
        LagSettings s = settings;
        return new FixExecutor(server, s.cullLeave(), new ProtectionRules(s.protectedEntityTypes()));
    }

    // ---- the tick ----

    private void onServerTick(ServerTickEvent.Post event) {
        if (stopped) {
            return;
        }
        long now = clock.millis();
        long tickNanos = 0;
        try {
            applySettings();
            tickNanos = tickNanos();
            pace = pace(server.tickRateManager());
            health.pace(pace);
            if (pace.paused()) {
                dropAutomaticCheck();
            }
            health.recordTick(tickNanos);
        } catch (RuntimeException e) {
            failed("tickHealth", e);
        }
        try {
            Optional<Investigation.Result> result = investigation.tick(tickNanos, now);
            if (result.isPresent()) {
                awaitingCount = result.get();
                awaitingSince = now;
                int loadedNow = 0;
                for (ServerLevel level : server.getAllLevels()) {
                    loadedNow += level.getChunkSource().getLoadedChunksCount();
                }
                countBaseline = GrowthAnalyzer.baseline(snapshots.history(), trendWindow(), now, loadedNow);
                snapshots.countNow(countBaseline);
            }
        } catch (RuntimeException | LinkageError e) {
            failed("investigation", e);
        }
        try {
            if (now - lastTriggerCheck >= TRIGGER_CHECK_MILLIS) {
                lastTriggerCheck = now;
                publishSpeed();
                if (!investigation.isRunning() && !pace.paused()) {
                    Optional<LagTrigger.Reason> recheck = trigger.dueRecheck();
                    if (recheck.isPresent()) {
                        startInvestigation(recheck.get(), true);
                    } else {
                        trigger.check(health, settings).ifPresent(r -> startInvestigation(r, false));
                    }
                }
            }
        } catch (RuntimeException e) {
            failed("trigger", e);
        }
        try {
            // snapshots wait while an investigation measures, so they never show up in its numbers
            if (!investigation.isRunning()) {
                snapshots.step(server, now);
            }
        } catch (RuntimeException | LinkageError e) {
            failed("snapshot", e);
        }
        Investigation.Result measured = awaitingCount;
        if (measured != null && (!snapshots.isCountingNow() || now - awaitingSince >= MAX_COUNT_WAIT_MILLIS)) {
            awaitingCount = null;
            try {
                finish(measured, snapshots.takeFresh());
            } catch (RuntimeException | LinkageError e) {
                failed("investigation", e);
            } finally {
                trigger.finished();
            }
        }
    }

    /** What {@code /tick} set: the rate, and whether the game is frozen, stepping or sprinting. */
    private static TickPace pace(ServerTickRateManager m) {
        return new TickPace(m.tickrate(), m.isFrozen() || m.isSprinting());
    }

    /** Once a second: the speed Crash Detective's snapshot writer may read from its own thread. */
    private void publishSpeed() {
        try {
            publishedTps = tpsNow();
            publishedMspt = msptNow();
        } catch (RuntimeException | LinkageError e) {
            failed("publishSpeed", e);
        }
    }

    /**
     * The tick time everything here works with: the last finished tick's whole {@code tickServer} time, which
     * includes the end-of-tick server event. The game's own number leaves that event out, so it is only the fallback
     * when the whole-tick hook did not install (logged once).
     */
    private long tickNanos() {
        boolean hooked = TickProbe.fullTickHooked;
        if (!hooked && !loggedTickFallback) {
            loggedTickFallback = true;
            ServerMultiTool.LOGGER.warn("Lag Detective: the whole-tick timer is not installed; tick times fall back "
                    + "to the game's own number, which leaves out mod work at the end of each tick.");
        }
        return TickDuration.pick(hooked, TickProbe.lastFullTickNanos,
                server.getTickTimesNanos()[server.getTickCount() % 100]);
    }

    /** Applies reloaded settings on the server thread, from the next tick. */
    private void applySettings() {
        LagSettings s = settings;
        if (s == applied) {
            return;
        }
        snapshots.configure(s.snapshotIntervalMinutes(), s.trendWindowMinutes());
        if (applied != null && applied.fixTokenMinutes() != s.fixTokenMinutes()) {
            FixTokens tk = tokens;
            if (tk != null) {
                tk.setTtl(Duration.ofMinutes(s.fixTokenMinutes())); // buttons already sent keep working
            }
        }
        applied = s;
    }

    /** A check nobody asked for ends without an alert once the game is frozen or sprinting: its numbers mean nothing. */
    private void dropAutomaticCheck() {
        boolean measuring = investigation.running().filter(r -> r.reason() != LagTrigger.Reason.MANUAL).isPresent();
        boolean counting = awaitingCount != null && awaitingCount.done().reason() != LagTrigger.Reason.MANUAL;
        if (measuring || counting) {
            investigation.abort();
            awaitingCount = null;
            recheckRunning = false;
            trigger.finished();
        }
    }

    private boolean startInvestigation(LagTrigger.Reason reason, boolean recheck) {
        recheckRunning = false;
        try {
            TickEventSampler base = baseSampler;
            boolean started = investigation.start(reason, clock.millis(), settings.investigationSeconds(), server,
                    base == null ? null : base.fresh());
            if (started) {
                recheckRunning = recheck;
                trigger.started(reason);
                snapshots.abort();
            }
            return started;
        } catch (RuntimeException | LinkageError e) {
            failed("startInvestigation", e);
            investigation.abort();
            trigger.finished();
            return false;
        }
    }

    // ---- turning a finished run into a report and an alert ----

    private Duration trendWindow() {
        return Duration.ofMinutes(settings.trendWindowMinutes());
    }

    private void finish(Investigation.Result r, Optional<Snapshot> fresh) {
        LagSettings s = settings;
        SmtSettings core = ctx.settings().get();
        Texts t = ctx.texts();
        long now = clock.millis();
        LagTrigger.Reason reason = r.done().reason();
        double tps = tpsNow();
        double mspt = msptNow();

        Duration window = trendWindow();
        SnapshotHistory history = snapshots.history();
        List<Snapshot> inWindow = new ArrayList<>();
        for (Snapshot snap : history.all()) {
            if (snap.timeMillis() >= now - window.toMillis()) {
                inWindow.add(snap);
            }
        }
        Set<MemoryFinding> memory = MemoryClassifier.classify(inWindow);
        List<Growth> growth = GrowthAnalyzer.since(history, fresh, countBaseline, window, awaitingSince);

        Findings ranked = SuspectRanker.rank(r.timings(), r.totalTickNanos(), r.done().measuredSeconds(), growth,
                memory, nearby(core.areaRadiusBlocks(), now));
        List<Suspect> withFixes = new ArrayList<>();
        for (Suspect suspect : ranked.suspects()) {
            withFixes.add(suspect.withFixes(fixesFor(suspect.subject())));
        }
        Findings f = ranked.withSuspects(withFixes);
        try {
            lastHotspot = LagReport.alertTop(f).map(top -> LagReport.hotspotLine(t, top)).orElse(null);
        } catch (RuntimeException e) {
            failed("hotspot", e);
        }

        // fresh-item grace: only counted when dropped items lead, once, at the end of a run
        boolean wasRecheck = recheckRunning;
        recheckRunning = false;
        int grace = s.freshItemGraceSeconds();
        boolean itemsTop = FreshItemGrace.itemsAreTop(f, r.timings().totals());
        FreshItemGrace.ItemAges ages = FreshItemGrace.ItemAges.NONE;
        if (itemsTop && grace > 0) {
            try {
                ages = LagReport.alertTop(f).map(top -> itemAges(top.subject(), grace))
                        .orElse(FreshItemGrace.ItemAges.NONE);
            } catch (RuntimeException | LinkageError e) {
                failed("itemAges", e); // counts as "none": the alert goes out as usual
            }
        }
        boolean stillSlow = wasRecheck && FreshItemGrace.stillSlow(reason, health, r.avgMspt(), s);
        CommandSourceStack requester = manualRequester;
        manualRequester = null;
        switch (FreshItemGrace.decide(reason, wasRecheck, itemsTop, ages, stillSlow, s)) {
            case DEFER -> {
                logQuiet(t.get("lag.log.freshDeferred", grace), "fresh-deferred");
                trigger.scheduleRecheck(reason, Duration.ofSeconds(grace));
                return;
            }
            case QUIET -> {
                logQuiet(t.get("lag.log.recheckQuiet"), "recheck-quiet");
                return;
            }
            case ALERT -> {
            }
        }
        int freshNote = FreshItemGrace.showNote(grace, itemsTop, ages) ? grace : 0;

        Optional<TrendDetector.Trend> trend = TrendDetector.detect(health.buckets(), s);
        Severity severity = SeverityRule.of(reason, tps, r.avgMspt(), f, s, health.rate());
        String text = LagReport.reportText(t, reason, severity, trend, tps, mspt, f, growth, spark.isPresent(), now,
                !TickProbe.fullTickHooked, freshNote, health.rate());
        Optional<String> reportName = ctx.reports().write(ID, text).map(Path::getFileName).map(Path::toString);
        Alert alert = LagReport.alert(t, reason, severity, f, trend, reportName,
                suspect -> suggestedFixes(t, suspect, reportName.orElse("")), freshNote, mspt);
        if (reason == LagTrigger.Reason.MANUAL && severity == Severity.INFO) {
            // healthy server: only the person who asked, the log and the report store; never Discord
            ctx.alerts().sendForced(alert, EnumSet.of(Channel.LOG));
            tellRequester(requester, InGameAlertSink.lines(t, alert));
        } else if (reason == LagTrigger.Reason.MANUAL) {
            // a staff member asked for this one: always show the result, even right after an earlier one
            ctx.alerts().sendForced(alert);
        } else {
            ctx.alerts().send(alert);
        }
    }

    /** Sends lines to whoever ran the check: a player if still online, else the console or other source. */
    private void tellRequester(CommandSourceStack requester, List<Component> lines) {
        if (requester == null) {
            return;
        }
        if (requester.getEntity() instanceof ServerPlayer p) {
            ServerPlayer online = server.getPlayerList().getPlayer(p.getUUID());
            if (online != null) {
                lines.forEach(online::sendSystemMessage);
            }
            return;
        }
        lines.forEach(requester::sendSystemMessage);
    }

    private List<SuggestedFix> suggestedFixes(Texts t, Suspect suspect, String reportName) {
        FixTokens tk = tokens;
        if (tk == null) {
            return List.of();
        }
        Subject sub = suspect.subject();
        List<SuggestedFix> out = new ArrayList<>();
        for (FixKind kind : suspect.fixes()) {
            String token = tk.issue(new FixTarget(kind, sub.dimension(), sub.x(), sub.y(), sub.z(), sub.id(),
                    reportName));
            out.add(new SuggestedFix(t.get("lag.fix.desc." + kind.name().toLowerCase(Locale.ROOT)),
                    Optional.of(FIX_COMMAND + token)));
        }
        return out;
    }

    /** Fixes need a place to act on; a suspect without one gets none. */
    private List<FixKind> fixesFor(Subject s) {
        if (!s.hasPosition()) {
            return List.of();
        }
        int itemsAndOrbs = s.kind() == Subject.Kind.CHUNK ? itemsAndOrbsInChunk(s) : 0;
        return FixPlanner.fixesFor(s.kind(), true, s.id(), isMobType(s.id()), itemsAndOrbs);
    }

    private boolean isMobType(String typeId) {
        if (snapshots.isMobType(typeId)) {
            return true;
        }
        ResourceLocation key = ResourceLocation.tryParse(typeId);
        if (key == null || !BuiltInRegistries.ENTITY_TYPE.containsKey(key)) {
            return false;
        }
        EntityType<?> type = BuiltInRegistries.ENTITY_TYPE.get(key);
        return type != null && type.getCategory() != MobCategory.MISC;
    }

    /** Dropped items and XP orbs in the suspect's chunk right now (0 when the chunk isn't loaded). */
    private int itemsAndOrbsInChunk(Subject s) {
        for (ServerLevel level : server.getAllLevels()) {
            if (!level.dimension().location().toString().equals(s.dimension())) {
                continue;
            }
            int cx = s.x() >> 4;
            int cz = s.z() >> 4;
            if (level.getChunkSource().getChunkNow(cx, cz) == null) {
                return 0;
            }
            AABB box = new AABB(cx * 16, level.getMinBuildHeight(), cz * 16, cx * 16 + 16, level.getMaxBuildHeight(),
                    cz * 16 + 16);
            return level.getEntitiesOfClass(Entity.class, box,
                    e -> e instanceof ItemEntity || e instanceof ExperienceOrb).size();
        }
        return 0;
    }

    /** Prints a quiet-path line to the console and records it as an INFO alert in alerts.log only. */
    private void logQuiet(String line, String key) {
        ServerMultiTool.LOGGER.info(line);
        try {
            ctx.alerts().sendForced(new Alert(ID, Severity.INFO, line, "", Optional.empty(), List.of(),
                    Optional.empty(), key), EnumSet.of(Channel.LOG));
        } catch (RuntimeException | LinkageError e) {
            failed("logQuiet", e);
        }
    }

    /**
     * Dropped items and XP orbs in the 3x3 chunks around {@code s} (the area "clear items" acts on), loaded chunks
     * only, and how many of them are younger than {@code graceSeconds}. Age is the game's own counter: the item's
     * {@code getAge()}, the orb's {@code age} field; both are saved with the entity, so a chunk reload doesn't make
     * an old pile look fresh. Runs once when an investigation ends, never per tick.
     */
    private FreshItemGrace.ItemAges itemAges(Subject s, int graceSeconds) {
        if (!s.hasPosition()) {
            return FreshItemGrace.ItemAges.NONE;
        }
        for (ServerLevel level : server.getAllLevels()) {
            if (!level.dimension().location().toString().equals(s.dimension())) {
                continue;
            }
            int fresh = 0;
            int total = 0;
            int cx = s.x() >> 4;
            int cz = s.z() >> 4;
            for (int dx = -1; dx <= 1; dx++) {
                for (int dz = -1; dz <= 1; dz++) {
                    int x = cx + dx;
                    int z = cz + dz;
                    if (level.getChunkSource().getChunkNow(x, z) == null) {
                        continue;
                    }
                    AABB box = new AABB(x * 16, level.getMinBuildHeight(), z * 16, x * 16 + 16,
                            level.getMaxBuildHeight(), z * 16 + 16);
                    for (Entity e : level.getEntitiesOfClass(Entity.class, box,
                            e -> e instanceof ItemEntity || e instanceof ExperienceOrb)) {
                        total++;
                        if (FreshItemGrace.isFresh(ageTicks(e), graceSeconds)) {
                            fresh++;
                        }
                    }
                }
            }
            return new FreshItemGrace.ItemAges(fresh, total);
        }
        return FreshItemGrace.ItemAges.NONE;
    }

    /** An item's or orb's age in ticks; -1 (not fresh) when the orb's age can't be read. */
    private int ageTicks(Entity e) {
        if (e instanceof ItemEntity item) {
            return item.getAge();
        }
        try {
            return ((ExperienceOrbAccessor) e).servermultitool$getAge();
        } catch (ClassCastException | LinkageError ex) {
            failed("orbAge", ex);
            return -1;
        }
    }

    /**
     * Who was near a suspect, from the activity history: players seen within {@code radius} blocks in the last
     * 20 minutes, and the last player who interacted there. A chunk or type line stands for everything
     * there, not only the thing its place points at, so for those only the horizontal distance counts.
     */
    private SuspectRanker.NearbyLookup nearby(int radius, long now) {
        List<ActivityEntry> entries = ctx.activity().snapshot();
        long earliest = now - NEARBY_LOOKBACK.toMillis();
        return new SuspectRanker.NearbyLookup() {
            @Override
            public List<String> playersNear(Subject s) {
                Set<String> names = new LinkedHashSet<>();
                for (int i = entries.size() - 1; i >= 0; i--) {
                    ActivityEntry e = entries.get(i);
                    if (e.timeMillis() >= earliest && near(e, s, radius)) {
                        names.add(e.playerName());
                    }
                }
                return List.copyOf(names);
            }

            @Override
            public boolean isMobType(String typeId) {
                return LagDetectiveModule.this.isMobType(typeId);
            }

            @Override
            public Optional<String> lastInteractor(Subject s) {
                for (int i = entries.size() - 1; i >= 0; i--) {
                    ActivityEntry e = entries.get(i);
                    if (e.type().isInteraction() && near(e, s, radius)) {
                        return Optional.of(e.playerName());
                    }
                }
                return Optional.empty();
            }
        };
    }

    private static boolean near(ActivityEntry e, Subject s, int r) {
        if (!e.dimension().equals(s.dimension())
                || Math.abs((long) e.x() - s.x()) > r || Math.abs((long) e.z() - s.z()) > r) {
            return false;
        }
        boolean oneThing = s.kind() == Subject.Kind.BLOCK_ENTITY || s.kind() == Subject.Kind.ENTITY;
        return !oneThing || Math.abs((long) e.y() - s.y()) <= r;
    }

    // ---- helpers ----

    private LagSettings lagSettings(SmtSettings s) {
        try {
            return s.moduleSettings(ID, LagSettings.class);
        } catch (RuntimeException e) {
            failed("settings", e);
            return LagSettings.defaults();
        }
    }

    /** Builds the mod package index off the server thread; until it is ready, tick-event time stays unsplit. */
    private void buildSamplerInBackground() {
        baseSampler = null;
        Thread t = new Thread(() -> {
            TickEventSampler built = TickEventSampler.create();
            if (!stopped) {
                baseSampler = built;
            }
        }, "SMT-LagModIndex");
        t.setDaemon(true);
        t.start();
    }

    private void failed(String site, Throwable e) {
        if (failedSites.add(site)) {
            ServerMultiTool.LOGGER.warn("Lag Detective step '{}' failed ({}); the game goes on unaffected and "
                    + "further failures here are not logged.", site, e.getClass().getSimpleName(), e);
        }
    }
}
