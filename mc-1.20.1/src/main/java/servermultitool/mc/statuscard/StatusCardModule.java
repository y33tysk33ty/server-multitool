package servermultitool.mc.statuscard;

import java.net.http.HttpClient;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.fml.ModList;
import net.minecraftforge.fml.loading.FMLPaths;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.server.ServerLifecycleHooks;
import servermultitool.ServerMultiTool;
import servermultitool.core.config.SmtSettings;
import servermultitool.core.lag.TickPace;
import servermultitool.core.module.ModuleContext;
import servermultitool.core.module.ModuleSettingsParser;
import servermultitool.core.module.SmtModule;
import servermultitool.core.statuscard.CardFacts;
import servermultitool.core.statuscard.CardSaver;
import servermultitool.core.statuscard.CardSender;
import servermultitool.core.statuscard.CardSettings;
import servermultitool.core.statuscard.CardSettingsParser;
import servermultitool.core.statuscard.CardState;
import servermultitool.core.statuscard.StatusCard;

/** Status Card: keeps one Discord message up to date with how the server is doing. The rules are in {@link StatusCard}. */
public final class StatusCardModule implements SmtModule {
    public static final String ID = "status_card";
    /** Minecraft and the loader count as mods in the mod list. */
    private static final int NOT_MODS = 2;

    private static volatile StatusCardModule current;

    private ModuleContext ctx;
    private MinecraftServer server;
    private Instant started;
    private CardSettings settings = CardSettings.DEFAULTS;
    private volatile StatusCard card;
    private volatile CardSaver saver;
    private CardSender sender;
    private StatusCardListener listener;

    /** The server crashed or is stuck: shows it on the card right away. Any thread; never throws. */
    public static void crashed() {
        try {
            StatusCardModule m = current;
            if (m != null) {
                m.offline();
            }
        } catch (Throwable ignored) {
            // never make a crash worse
        }
    }

    @Override
    public String id() {
        return ID;
    }

    @Override
    public Optional<ModuleSettingsParser<?>> settingsParser() {
        return Optional.of(new CardSettingsParser());
    }

    @Override
    public void start(ModuleContext ctx) {
        this.ctx = ctx;
        this.server = ServerLifecycleHooks.getCurrentServer();
        this.started = Instant.now();
        this.settings = read(ctx.settings().get());
        Path file = FMLPaths.GAMEDIR.get().resolve("servermultitool").resolve("status-card").resolve("state.json");
        CardState state = CardState.load(file, LocalDate.now(settings.timeZone()));
        this.sender = new CardSender(HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build(),
                Clock.systemUTC(), ctx.texts(), ctx.log(), state.webhookId, state.messageId, this::posted);
        this.card = new StatusCard(settings, state, sender, Clock.systemUTC(), ctx.texts(), ctx.log());
        this.saver = new CardSaver(file, card::snapshot, ctx.texts(), ctx.log());
        this.listener = new StatusCardListener(this);
        MinecraftForge.EVENT_BUS.register(listener);
        current = this;
        ServerMultiTool.LOGGER.info(ctx.texts().get("statuscard.log.started", settings.refreshSeconds()));
    }

    @Override
    public void stop() {
        if (current == this) {
            current = null;
        }
        StatusCardListener l = listener;
        listener = null;
        if (l != null) {
            MinecraftForge.EVENT_BUS.unregister(l);
        }
        if (card != null) {
            card.offline(); // done already, unless the stop skipped the event (a crash)
        }
        if (sender != null) {
            sender.close();
        }
        if (saver != null) {
            saver.close();
        }
    }

    @Override
    public void onSettingsReloaded(SmtSettings s) {
        settings = read(s);
        card.settings(settings);
    }

    private static CardSettings read(SmtSettings s) {
        try {
            return s.moduleSettings(ID, CardSettings.class);
        } catch (RuntimeException e) {
            ServerMultiTool.LOGGER.warn("Status Card settings could not be read; using the defaults.");
            return CardSettings.DEFAULTS;
        }
    }

    private void posted(String webhookId, String messageId) {
        card.remember(webhookId, messageId);
        saver.saveSoon();
    }

    ModuleContext context() {
        return ctx;
    }

    MinecraftServer server() {
        return server;
    }

    StatusCard card() {
        return card;
    }

    void serverStarted() {
        started = Instant.now();
    }

    void tick() {
        if (card.tick(this::facts, this::online)) {
            saver.saveSoon();
        }
    }

    void offline() {
        card.offline();
        saver.saveSoon();
    }

    private List<UUID> online() {
        return server.getPlayerList().getPlayers().stream().map(ServerPlayer::getUUID).toList();
    }

    private CardFacts facts() {
        String name = ctx.settings().get().serverName();
        ServerLevel world = server.overworld();
        Runtime memory = Runtime.getRuntime();
        return new CardFacts(name.isBlank() ? "Minecraft Server" : name.strip(), settings.address(), server.getMotd(),
                server.getPlayerCount(), server.getMaxPlayers(),
                server.getPlayerList().getPlayers().stream().map(p -> p.getGameProfile().getName()).toList(), started,
                server.getAverageTickTime(), TickPace.NORMAL_RATE, loader(),
                server.getServerVersion(), Math.max(0, ModList.get().size() - NOT_MODS),
                memory.totalMemory() - memory.freeMemory(), memory.maxMemory(), world.getDayTime() / 24000,
                world.isThundering() ? "Thunderstorm" : world.isRaining() ? "Rain" : "Clear");
    }

    /** From the mod list, where each loader has its own name; their version classes differ. */
    private static String loader() {
        return ModList.get().getModContainerById("forge").map(c -> c.getModInfo().getDisplayName() + " "
                + c.getModInfo().getVersion()).orElse("Forge");
    }
}
