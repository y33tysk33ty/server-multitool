package servermultitool.mc.playtime;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSource;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.TextColor;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.fml.ModList;
import net.neoforged.fml.loading.FMLPaths;
import net.neoforged.neoforge.server.ServerLifecycleHooks;
import servermultitool.ServerMultiTool;
import servermultitool.core.config.SmtSettings;
import servermultitool.core.module.ModuleContext;
import servermultitool.core.module.ModuleSettingsParser;
import servermultitool.core.module.SmtModule;
import servermultitool.core.playtime.AfkTracker;
import servermultitool.core.playtime.CommandAnswer;
import servermultitool.core.playtime.NeoEssentialsAfk;
import servermultitool.core.playtime.NoRankConnector;
import servermultitool.core.playtime.OtherAfk;
import servermultitool.core.playtime.PlaytimeEngine;
import servermultitool.core.playtime.PlaytimeSaver;
import servermultitool.core.playtime.PlaytimeSettings;
import servermultitool.core.playtime.PlaytimeSettingsParser;
import servermultitool.core.playtime.PlaytimeStore;
import servermultitool.core.playtime.RankConnector;
import servermultitool.core.text.Texts;

/**
 * Playtime: counts every player's active (not AFK) time, gives ranks at set times and pays a salary. The rules are in
 * {@link PlaytimeEngine}; this connects them to the running server. Server thread only.
 */
public final class PlaytimeModule implements SmtModule {
    public static final String ID = "playtime";

    private static volatile PlaytimeModule current;

    private ModuleContext ctx;
    private MinecraftServer server;
    private volatile PlaytimeSettings settings = PlaytimeSettings.DEFAULTS;
    private RankConnector connector;
    private PlaytimeStore store;
    private PlaytimeSaver saver;
    private AfkTracker afk;
    private OtherAfk otherAfk = OtherAfk.NONE;
    /** Its settings are looked at a second later: it may load them after this module starts. */
    private boolean otherAfkToCheck;
    private PlaytimeEngine engine;
    private PlaytimeListener listener;
    /** Something was given this second: save at its end, once for all players. */
    private boolean saveWanted;
    /** Commands whose answer was logged already, by name. */
    private final Set<String> answersLogged = new HashSet<>();

    /** The running module, for the commands; empty when Playtime is off. */
    public static Optional<PlaytimeModule> current() {
        return Optional.ofNullable(current);
    }

    @Override
    public String id() {
        return ID;
    }

    @Override
    public Optional<ModuleSettingsParser<?>> settingsParser() {
        return Optional.of(new PlaytimeSettingsParser());
    }

    @Override
    public void start(ModuleContext ctx) {
        this.ctx = ctx;
        this.server = ServerLifecycleHooks.getCurrentServer();
        this.settings = read(ctx.settings().get());
        this.answersLogged.clear();
        this.saveWanted = false;
        Path file = FMLPaths.GAMEDIR.get().resolve("servermultitool").resolve("playtime").resolve("players.json");
        Consumer<String> warn = m -> ctx.log().accept("Playtime: " + m);
        this.store = PlaytimeStore.load(file, warn);
        this.afk = new AfkTracker(() -> System.nanoTime() / 1_000_000);
        this.connector = RankConnectors.create(server, settings, this::run, ctx.texts(), ctx.log());
        this.engine = new PlaytimeEngine(store, afk, () -> settings, () -> connector, ctx.texts(), new GameOutput());
        this.saver = new PlaytimeSaver(file, store, warn);
        this.otherAfk = connectOtherAfk();
        this.listener = new PlaytimeListener(this);
        NeoForge.EVENT_BUS.register(listener);
        current = this;
        logStarted();
    }

    @Override
    public void stop() {
        if (current == this) {
            current = null;
        }
        PlaytimeListener l = listener;
        listener = null;
        if (l != null) {
            NeoForge.EVENT_BUS.unregister(l);
        }
        PlaytimeSaver s = saver;
        saver = null;
        if (s != null) {
            s.close();
        }
    }

    @Override
    public void onSettingsReloaded(SmtSettings s) {
        settings = read(s);
        answersLogged.clear();
        connector = RankConnectors.create(server, settings, this::run, ctx.texts(), ctx.log());
        otherAfk = connectOtherAfk();
        engine.settingsChanged();
        logStarted();
    }

    private OtherAfk connectOtherAfk() {
        return ModList.get().isLoaded("neoessentials")
                ? NeoEssentialsAfk.connect(ctx.texts(), ctx.log()) : OtherAfk.NONE;
    }

    private static PlaytimeSettings read(SmtSettings s) {
        try {
            return s.moduleSettings(ID, PlaytimeSettings.class);
        } catch (RuntimeException e) {
            ServerMultiTool.LOGGER.warn("Playtime settings could not be read; using the defaults.");
            return PlaytimeSettings.DEFAULTS;
        }
    }

    private void logStarted() {
        Texts t = ctx.texts();
        ServerMultiTool.LOGGER.info(t.get("playtime.log.started", connector.describe(), settings.milestones().size(),
                t.get(settings.salary().active() ? "playtime.log.on" : "playtime.log.off")));
        if (otherAfk != OtherAfk.NONE) {
            ServerMultiTool.LOGGER.info(t.get("playtime.log.afkLink"));
            otherAfkToCheck = true;
        }
    }

    MinecraftServer server() {
        return server;
    }

    Texts texts() {
        return ctx.texts();
    }

    public PlaytimeSettings settings() {
        return settings;
    }

    public RankConnector connector() {
        return connector;
    }

    public PlaytimeStore store() {
        return store;
    }

    public PlaytimeEngine engine() {
        return engine;
    }

    AfkTracker afk() {
        return afk;
    }

    /** The AFK state of another mod that has one. */
    OtherAfk otherAfk() {
        return otherAfk;
    }

    /** The player clicked a slot in a chest, machine or their inventory. */
    public void clickedSlot(ServerPlayer p, int slot) {
        PlaytimeListener l = listener;
        if (l != null) {
            l.clickedSlot(p, slot);
        }
    }

    /** Saves what changed, on the save thread. */
    void saveNow() {
        saveWanted = false;
        PlaytimeSaver s = saver;
        if (s != null) {
            s.saveSoon();
        }
    }

    /** Once, a second after a start or reload. */
    void checkOtherAfk() {
        if (otherAfkToCheck) {
            otherAfkToCheck = false;
            otherAfk.checkSettings();
        }
    }

    /** The end of a second: saves if something was given in it. */
    void saveIfWanted() {
        if (saveWanted) {
            saveNow();
        }
    }

    /** Tells everyone that a player went AFK or came back, if the settings say so and no other mod does it. */
    void announce(ServerPlayer p, boolean gone) {
        if (settings.afkMessages() && !otherAfk.announces(gone)) {
            server.getPlayerList().broadcastSystemMessage(Component.literal(texts().get(
                    gone ? "playtime.afk.gone" : "playtime.afk.back", p.getGameProfile().getName())), false);
        }
    }

    /**
     * Runs a console command without showing its answer in staff chat. 0 means the game reported that it failed; what
     * it said is then logged, once per command name until the settings are reloaded.
     */
    private int run(String command) {
        List<String> answers = new ArrayList<>();
        CommandAnswer answer = new CommandAnswer();
        int result;
        try {
            server.getCommands().performPrefixedCommand(server.createCommandSourceStack()
                    .withSource(new Quiet(answers, answer)).withCallback(answer::result), command);
            result = answer.value();
        } catch (RuntimeException | LinkageError e) {
            answers.add(e.getClass().getSimpleName());
            result = 0;
        }
        String name = command.split("\\s", 2)[0];
        if (result == 0 && !answers.isEmpty() && answersLogged.add(name)) {
            ctx.log().accept(texts().get("playtime.log.commandOutput", name, String.join(" / ", answers)));
        }
        return result;
    }

    /** Collects what a command answers. */
    private record Quiet(List<String> answers, CommandAnswer answer) implements CommandSource {
        @Override
        public void sendSystemMessage(Component message) {
            answers.add(message.getString());
            if (TextColor.fromLegacyFormat(ChatFormatting.RED).equals(message.getStyle().getColor())) {
                answer.errorLine(); // CommandSourceStack.sendFailure makes its lines red
            }
        }

        @Override
        public boolean acceptsSuccess() {
            return true;
        }

        @Override
        public boolean acceptsFailure() {
            return true;
        }

        @Override
        public boolean shouldInformAdmins() {
            return false;
        }
    }

    private final class GameOutput implements PlaytimeEngine.Output {
        @Override
        public int run(String command) {
            return PlaytimeModule.this.run(command);
        }

        @Override
        public void tell(UUID player, String text) {
            ServerPlayer p = server.getPlayerList().getPlayer(player);
            if (p != null) {
                p.sendSystemMessage(Component.literal(text));
            }
        }

        @Override
        public void warn(String text) {
            ctx.log().accept(text);
        }

        @Override
        public void info(String text) {
            ServerMultiTool.LOGGER.info(text);
        }

        @Override
        public void saveSoon() {
            saveWanted = true;
        }
    }
}
