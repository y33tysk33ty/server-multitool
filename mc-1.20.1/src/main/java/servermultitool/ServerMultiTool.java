package servermultitool;

import java.nio.file.Path;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import net.minecraft.server.MinecraftServer;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.RegisterCommandsEvent;
import net.minecraftforge.event.server.ServerAboutToStartEvent;
import net.minecraftforge.event.server.ServerStartingEvent;
import net.minecraftforge.event.server.ServerStoppedEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.IExtensionPoint;
import net.minecraftforge.fml.ModLoadingContext;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.loading.FMLEnvironment;
import net.minecraftforge.fml.loading.FMLPaths;
import net.minecraftforge.network.NetworkConstants;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import servermultitool.core.activity.ActivityHistory;
import servermultitool.core.activity.AreaPresence;
import servermultitool.core.alert.AlertDeduper;
import servermultitool.core.alert.AlertLogSink;
import servermultitool.core.alert.AlertService;
import servermultitool.core.alert.AlertSink;
import servermultitool.core.alert.Channel;
import servermultitool.core.alert.DiscordRouter;
import servermultitool.core.alert.DiscordWebhookSink;
import servermultitool.core.config.LegacyMigration;
import servermultitool.core.config.SettingsLoader;
import servermultitool.core.config.SmtSettings;
import servermultitool.core.log.ActionLog;
import servermultitool.core.module.ModuleContext;
import servermultitool.core.module.ModuleManager;
import servermultitool.core.report.ReportStore;
import servermultitool.core.text.Texts;
import servermultitool.mc.ActivityListener;
import servermultitool.mc.InGameAlertSink;
import servermultitool.mc.SmtCommand;
import servermultitool.mc.SmtPermissions;
import servermultitool.mc.blocklog.BlockLogModule;
import servermultitool.mc.crash.CrashDetectiveModule;
import servermultitool.mc.lag.LagDetectiveModule;
import servermultitool.mc.lag.TickProbe;
import servermultitool.mc.playtime.PlaytimeCommands;
import servermultitool.mc.playtime.PlaytimeModule;
import servermultitool.mc.statuscard.StatusCardModule;

@Mod(ServerMultiTool.MOD_ID)
public class ServerMultiTool {
    public static final String MOD_ID = "servermultitool";
    public static final Logger LOGGER = LoggerFactory.getLogger("Server MultiTool");

    /** The services of the running server; commands and listeners read them through {@link #runtime()}. */
    public record Runtime(MinecraftServer server, Path root, Texts texts, SmtSettings settings, AlertService alerts,
                          ActionLog actions, ReportStore reports, ActivityHistory history, AreaPresence presence,
                          ModuleManager modules) {
        /** Shows only the settings, through {@link SmtSettings#toString()}, which hides the webhook URL. */
        @Override
        public String toString() {
            return "Runtime[settings=" + settings + "]";
        }
    }

    private static final Clock CLOCK = Clock.systemUTC();
    private static volatile Runtime runtime;
    private static volatile ActivityListener activityListener;
    /** The module context built at ServerAboutToStartEvent, used for the modules' start at ServerStartingEvent. */
    private static volatile ModuleContext pendingContext;
    /** The settings of the last start; what module contexts see while no runtime is published. */
    private static volatile SmtSettings lastSettings;

    public ServerMultiTool() {
        ModLoadingContext.get().registerExtensionPoint(IExtensionPoint.DisplayTest.class,
                () -> new IExtensionPoint.DisplayTest(() -> NetworkConstants.IGNORESERVERONLY, (a, b) -> true));
        if (FMLEnvironment.dist.isClient()) {
            LOGGER.info("Server MultiTool is server-only; doing nothing on the client.");
            return;
        }
        MinecraftForge.EVENT_BUS.addListener(SmtPermissions::register);
        MinecraftForge.EVENT_BUS.addListener((RegisterCommandsEvent e) -> SmtCommand.register(e.getDispatcher()));
        MinecraftForge.EVENT_BUS.addListener((RegisterCommandsEvent e) -> PlaytimeCommands.register(e.getDispatcher()));
        // last, so another mod's /afk is kept
        MinecraftForge.EVENT_BUS.addListener(EventPriority.LOWEST, false, RegisterCommandsEvent.class,
                e -> PlaytimeCommands.registerAfk(e.getDispatcher()));
        MinecraftForge.EVENT_BUS.register(new Lifecycle());
        if (Boolean.getBoolean(TickProbe.SelfTest.PROPERTY)) {
            MinecraftForge.EVENT_BUS.register(new TickProbe.SelfTest());
        }
    }

    public static Optional<Runtime> runtime() {
        return Optional.ofNullable(runtime);
    }

    /**
     * Re-reads the config folder. When the new settings were applied, returns the names of the files that could not
     * be read: each keeps its previous settings (the loader's warning names it and the line) while the other files
     * apply. Returns empty only when the reload itself failed, in which case all previous settings stay in force and
     * a warning is logged. Never waits on a slow sink: replaced sinks are closed off the calling thread.
     */
    public static Optional<List<String>> reload() {
        Runtime old = runtime;
        if (old == null) {
            return Optional.empty();
        }
        try {
            SettingsLoader.Result loaded = SettingsLoader.load(FMLPaths.CONFIGDIR.get(),
                    old.modules().settingsParsers(), Optional.of(old.settings()), LOGGER::warn).result();
            SmtSettings s = loaded.settings();
            AlertDeduper deduper = old.alerts().deduper();
            if (!deduper.cooldown().equals(s.dedupeCooldown())) {
                deduper = new AlertDeduper(CLOCK, s.dedupeCooldown());
            }
            old.alerts().replace(s.channels(),
                    buildSinks(old.server(), old.root(), old.texts(), s, old.alerts().sinks()), deduper);
            old.history().updateLimits(s.activityWindow(), s.activityMaxEntries());
            SmtPermissions.setFallbackOpLevel(s.fallbackOpLevel());
            runtime = new Runtime(old.server(), old.root(), old.texts(), s, old.alerts(), old.actions(),
                    old.reports(), old.history(), old.presence(), old.modules());
            old.modules().reloadAll(s);
            return Optional.of(loaded.unreadableFiles());
        } catch (Exception e) {
            LOGGER.warn("Reloading the settings failed ({}); keeping the previous settings.",
                    e.getClass().getSimpleName());
            return Optional.empty();
        }
    }

    /** The live settings; never null once a start got as far as loading them. */
    private static SmtSettings currentSettings() {
        Runtime r = runtime;
        return r == null ? lastSettings : r.settings();
    }

    /**
     * Builds the sink list for the given settings. Discord gets a {@link DiscordRouter} (per-event message and
     * webhook). Senders of the router in {@code current} whose link is still configured are handed over, so a reload
     * neither closes them nor drops their queues. Links are never logged.
     */
    private static List<AlertSink> buildSinks(MinecraftServer server, Path root, Texts texts, SmtSettings s,
                                              List<AlertSink> current) {
        List<AlertSink> sinks = new ArrayList<>();
        sinks.add(new AlertLogSink(root.resolve("logs").resolve("alerts.log"), CLOCK));
        sinks.add(new InGameAlertSink(server, texts));
        if (s.channels().get(Channel.DISCORD).enabled()) {
            List<DiscordRouter> previous = new ArrayList<>();
            List<DiscordWebhookSink> reusable = new ArrayList<>();
            for (AlertSink existing : current) {
                if (existing instanceof DiscordRouter r) {
                    previous.add(r);
                    reusable.addAll(r.senders());
                }
            }
            DiscordRouter router = new DiscordRouter(s, texts, reusable,
                    url -> new DiscordWebhookSink(url, LOGGER::warn), LOGGER::warn);
            previous.forEach(r -> r.keepOpen(router.senders()));
            sinks.add(router);
        }
        return sinks;
    }

    public static final class Lifecycle {
        @SubscribeEvent
        public void onAboutToStart(ServerAboutToStartEvent event) {
            try {
                prepare(event.getServer());
            } catch (Exception | LinkageError e) {
                LOGGER.error("Server MultiTool failed to start: {}", e.getClass().getSimpleName(), e);
            }
        }

        @SubscribeEvent
        public void onStarting(ServerStartingEvent event) {
            try {
                start();
            } catch (Exception | LinkageError e) {
                LOGGER.error("Server MultiTool failed to start: {}", e.getClass().getSimpleName(), e);
            }
        }

        @SubscribeEvent
        public void onStopped(ServerStoppedEvent event) {
            ActivityListener listener = activityListener;
            activityListener = null;
            if (listener != null) {
                MinecraftForge.EVENT_BUS.unregister(listener);
            }
            Runtime r = runtime;
            runtime = null;
            if (r == null) {
                return;
            }
            try {
                r.modules().stopAll();
            } finally {
                r.alerts().close();
            }
        }

        /**
         * Loads the settings, builds the core services and the module context, and tells the modules the server is
         * about to start. On any failure it undoes what was built (runtime stays empty) and rethrows.
         */
        private static void prepare(MinecraftServer server) {
            List<AlertSink> sinks = null;
            AlertService alerts = null;
            ModuleManager modules = null;
            pendingContext = null;
            try {
                Path root = FMLPaths.GAMEDIR.get().resolve("servermultitool");
                Texts texts = Texts.loadDefault();
                modules = new ModuleManager(List.of(new LagDetectiveModule(), new CrashDetectiveModule(),
                        new BlockLogModule(), new PlaytimeModule(), new StatusCardModule()),
                        LOGGER::warn);
                SettingsLoader.Load load = SettingsLoader.load(FMLPaths.CONFIGDIR.get(), modules.settingsParsers(),
                        Optional.empty(), LOGGER::warn);
                if (load.migration() == LegacyMigration.Outcome.MIGRATED) {
                    LOGGER.info(texts.get("config.migrated"));
                }
                SettingsLoader.Result loaded = load.result();
                for (String file : loaded.unreadableFiles()) {
                    LOGGER.warn("Could not read {}; using the default settings for it.", file);
                }
                SmtSettings s = loaded.settings();
                lastSettings = s;
                SmtPermissions.setFallbackOpLevel(s.fallbackOpLevel());
                sinks = buildSinks(server, root, texts, s, List.of());
                alerts = new AlertService(s.channels(), sinks, new AlertDeduper(CLOCK, s.dedupeCooldown()),
                        LOGGER::warn);
                ActionLog actions = new ActionLog(root.resolve("logs").resolve("actions.log"), CLOCK, LOGGER::warn);
                ReportStore reports = new ReportStore(root.resolve("reports"), CLOCK, s.reportsMaxCount(),
                        s.reportsMaxAge(), LOGGER::warn);
                ActivityHistory history = new ActivityHistory(CLOCK, s.activityWindow(), s.activityMaxEntries());
                AreaPresence presence = new AreaPresence(s.areaRadiusBlocks());
                runtime = new Runtime(server, root, texts, s, alerts, actions, reports, history, presence, modules);
                ModuleContext ctx = new ModuleContext(alerts, reports, actions, history, presence, texts,
                        ServerMultiTool::currentSettings, LOGGER::warn);
                pendingContext = ctx;
                modules.aboutToStartAll(s, ctx);
            } catch (Exception | LinkageError e) {
                runtime = null;
                activityListener = null;
                pendingContext = null;
                cleanUpFailedStart(null, modules, alerts, sinks);
                throw e;
            }
        }

        /** Starts the modules with the context built in {@link #prepare}; on failure undoes everything and rethrows. */
        private static void start() {
            Runtime r = runtime;
            ModuleContext ctx = pendingContext;
            pendingContext = null;
            if (r == null || ctx == null) {
                return; // prepare failed (already logged and cleaned up)
            }
            ActivityListener listener = null;
            try {
                r.modules().startAll(r.settings(), ctx);
                listener = new ActivityListener();
                MinecraftForge.EVENT_BUS.register(listener);
                activityListener = listener;
            } catch (Exception | LinkageError e) {
                runtime = null;
                activityListener = null;
                cleanUpFailedStart(listener, r.modules(), r.alerts(), null);
                throw e;
            }
        }

        /** Best effort: each step is guarded so one failure does not hide the original error or skip the rest. */
        private static void cleanUpFailedStart(ActivityListener listener, ModuleManager modules,
                                               AlertService alerts, List<AlertSink> sinks) {
            if (listener != null) {
                try {
                    MinecraftForge.EVENT_BUS.unregister(listener);
                } catch (Exception | LinkageError ignored) {
                    // the listener only reads the (now empty) runtime
                }
            }
            if (modules != null) {
                try {
                    modules.stopAll();
                } catch (Exception | LinkageError ignored) {
                    // ModuleManager already isolates and logs module failures
                }
            }
            if (alerts != null) {
                alerts.close();
            } else if (sinks != null) {
                for (AlertSink sink : sinks) {
                    try {
                        sink.close();
                    } catch (Exception | LinkageError ignored) {
                        // nothing more to do while start is failing
                    }
                }
            }
        }
    }
}
