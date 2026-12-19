package servermultitool.mc.playtime;

import com.mojang.brigadier.context.ParsedCommandNode;
import com.mojang.brigadier.tree.CommandNode;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.common.util.FakePlayer;
import net.minecraftforge.event.CommandEvent;
import net.minecraftforge.event.ServerChatEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.EntityTeleportEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.event.level.LevelEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import servermultitool.ServerMultiTool;
import servermultitool.core.playtime.AfkTracker.Kind;
import servermultitool.core.playtime.CameraWatch;
import servermultitool.core.playtime.InputWatch;
import servermultitool.core.playtime.OtherAfk;
import servermultitool.core.playtime.PlaytimeSettings;

/** Feeds the server's ticks, chat, commands, joins and leaves to {@link PlaytimeModule}. Never throws into the game. */
final class PlaytimeListener {
    private static final int TICKS_PER_SECOND = 20;

    private final PlaytimeModule module;
    private final CameraWatch camera = new CameraWatch();
    private final InputWatch input = new InputWatch();
    /** Who typed another mod's {@code /afk} this tick; that mod's answer is known once the command has run. */
    private final Set<UUID> typedOtherAfk = new HashSet<>();
    private final Set<String> warned = new HashSet<>();
    private int ticks;
    private int secondsSinceSave;

    PlaytimeListener(PlaytimeModule module) {
        this.module = module;
    }

    @SubscribeEvent
    public void onTick(TickEvent.ServerTickEvent e) {
        if (e.phase != TickEvent.Phase.END) {
            return;
        }
        guard("another mod's /afk", this::followOtherAfk);
        if (++ticks < TICKS_PER_SECOND) {
            return;
        }
        ticks = 0;
        guard("AFK settings", module::checkOtherAfk);
        // a copy: a milestone's command may kick someone
        for (ServerPlayer p : List.copyOf(module.server().getPlayerList().getPlayers())) {
            if (!(p instanceof FakePlayer)) {
                guard("counting", () -> second(p));
            }
        }
        guard("saving", () -> {
            if (++secondsSinceSave >= module.settings().saveIntervalSeconds()) {
                secondsSinceSave = 0;
                module.saveNow();
            } else {
                module.saveIfWanted();
            }
        });
    }

    private void second(ServerPlayer p) {
        PlaytimeSettings s = module.settings();
        if (camera.turned(p.getUUID(), p.getYRot(), p.getXRot(), s.cameraTurnDegrees())) {
            active(p, Kind.CAMERA);
        }
        if (input.changed(p.getUUID(), p.getInventory().selected, p.isShiftKeyDown())) {
            active(p, Kind.INPUT);
        }
        if (module.afk().tick(p.getUUID(), s.afkAfterSeconds())) {
            module.otherAfk().gone(p.getUUID(), true);
            module.announce(p, true);
        } else if (module.otherAfk().isAfk(p.getUUID()) && module.afk().markedElsewhere(p.getUUID())) {
            module.announce(p, true);
        }
        module.engine().second(p.getUUID(), p.getGameProfile().getName());
    }

    private void active(ServerPlayer p, Kind kind) {
        boolean ended = module.afk().activity(p.getUUID(), kind);
        if (!module.afk().state(p.getUUID()).afk()) { // still AFK when they only just typed /afk
            module.otherAfk().active(p.getUUID());
        }
        if (ended) {
            module.announce(p, false);
        }
    }

    void clickedSlot(ServerPlayer p, int slot) {
        guard("a click", () -> {
            if (input.clicked(p.getUUID(), slot)) {
                active(p, Kind.INPUT);
            }
        });
    }

    private void followOtherAfk() {
        for (UUID id : typedOtherAfk) {
            ServerPlayer p = module.server().getPlayerList().getPlayer(id);
            boolean gone = module.otherAfk().isAfk(id);
            if (p != null && module.afk().follow(id, gone)) {
                module.announce(p, gone);
            }
        }
        typedOtherAfk.clear();
    }

    /** Also when another mod stops the message: the player did write it. */
    @SubscribeEvent(priority = EventPriority.LOWEST, receiveCanceled = true)
    public void onChat(ServerChatEvent e) {
        ServerPlayer p = e.getPlayer();
        if (p == null || p instanceof FakePlayer) {
            return;
        }
        if (module.server().isSameThread()) {
            guard("chat", () -> active(p, Kind.CHAT));
        } else {
            module.server().execute(() -> guard("chat", () -> active(p, Kind.CHAT)));
        }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST, receiveCanceled = true)
    public void onCommand(CommandEvent e) {
        guard("a command", () -> {
            CommandSourceStack src = e.getParseResults().getContext().getSource();
            if (!(src.getEntity() instanceof ServerPlayer p) || p instanceof FakePlayer) {
                return;
            }
            List<ParsedCommandNode<CommandSourceStack>> nodes = e.getParseResults().getContext().getNodes();
            CommandNode<CommandSourceStack> first = nodes.isEmpty() ? null : nodes.get(0).getNode();
            if (first == null || !PlaytimeCommands.isAfk(first.getName())) {
                active(p, Kind.COMMAND);
            } else if (!PlaytimeCommands.isOurAfk(first) && !e.isCanceled()) {
                if (module.otherAfk() != OtherAfk.NONE) {
                    typedOtherAfk.add(p.getUUID());
                } else if (module.afk().otherAfkCommand(p.getUUID())) {
                    module.announce(p, module.afk().state(p.getUUID()).afk());
                }
            }
        });
    }

    // The server turning a player (respawn, portal, teleport) is not them turning the camera.

    @SubscribeEvent
    public void onRespawn(PlayerEvent.PlayerRespawnEvent e) {
        camera.forget(e.getEntity().getUUID());
        input.forget(e.getEntity().getUUID());
    }

    @SubscribeEvent
    public void onDimensionChange(PlayerEvent.PlayerChangedDimensionEvent e) {
        camera.forget(e.getEntity().getUUID());
    }

    @SubscribeEvent
    public void onTeleport(EntityTeleportEvent e) {
        if (e.getEntity() instanceof ServerPlayer p) {
            camera.forget(p.getUUID());
        }
    }

    /** Last, so the rank mods have saved too. */
    @SubscribeEvent(priority = EventPriority.LOWEST)
    public void onWorldSave(LevelEvent.Save e) {
        if (e.getLevel() == module.server().overworld()) {
            guard("a world save", () -> module.engine().worldSaved());
        }
    }

    @SubscribeEvent
    public void onJoin(PlayerEvent.PlayerLoggedInEvent e) {
        if (e.getEntity() instanceof ServerPlayer p && !(p instanceof FakePlayer)) {
            guard("a join", () -> {
                camera.forget(p.getUUID());
                input.forget(p.getUUID());
                module.afk().join(p.getUUID());
                module.store().getOrCreate(p.getUUID(), p.getGameProfile().getName());
            });
        }
    }

    @SubscribeEvent
    public void onLeave(PlayerEvent.PlayerLoggedOutEvent e) {
        if (e.getEntity() instanceof ServerPlayer p && !(p instanceof FakePlayer)) {
            guard("a leave", () -> {
                camera.forget(p.getUUID());
                input.forget(p.getUUID());
                module.engine().leave(p.getUUID());
                module.saveNow();
            });
        }
    }

    /** One player's or event's error never stops the others; each kind is logged once. */
    private void guard(String what, Runnable body) {
        try {
            body.run();
        } catch (RuntimeException | LinkageError e) {
            if (warned.add(what)) {
                ServerMultiTool.LOGGER.error(
                        module.texts().get("playtime.log.error", what, e.getClass().getSimpleName()), e);
            }
        }
    }
}
