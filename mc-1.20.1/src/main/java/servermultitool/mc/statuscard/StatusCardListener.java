package servermultitool.mc.statuscard;

import java.util.HashSet;
import java.util.Set;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.common.util.FakePlayer;
import net.minecraftforge.event.ServerChatEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.event.server.ServerStartedEvent;
import net.minecraftforge.event.server.ServerStoppingEvent;
import net.minecraftforge.event.TickEvent;
import servermultitool.ServerMultiTool;

/** Feeds the server's start, ticks, chat, joins and stop to {@link StatusCardModule}. Never throws into the game. */
final class StatusCardListener {
    private final StatusCardModule module;
    private final Set<String> warned = new HashSet<>();

    StatusCardListener(StatusCardModule module) {
        this.module = module;
    }

    @SubscribeEvent
    public void onStarted(ServerStartedEvent e) {
        module.serverStarted();
    }

    @SubscribeEvent
    public void onTick(TickEvent.ServerTickEvent e) {
        if (e.phase == TickEvent.Phase.END) {
            guard("an update", module::tick);
        }
    }

    /** Also when another mod stops the message to send it its own way: the player did write it. */
    @SubscribeEvent(priority = EventPriority.LOWEST, receiveCanceled = true)
    public void onChat(ServerChatEvent e) {
        if (e.getPlayer() != null && !(e.getPlayer() instanceof FakePlayer)) {
            guard("chat", () -> module.card().chat()); // safe from any thread
        }
    }

    @SubscribeEvent
    public void onJoin(PlayerEvent.PlayerLoggedInEvent e) {
        if (e.getEntity() instanceof ServerPlayer p && !(p instanceof FakePlayer)) {
            guard("a join", () -> module.card().joined(p.getUUID(), module.server().getPlayerCount()));
        }
    }

    /** First, so the card is right even if another mod takes long to stop. */
    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public void onStopping(ServerStoppingEvent e) {
        guard("the stop", module::offline);
    }

    /** Each kind of error is logged once. */
    private void guard(String what, Runnable body) {
        try {
            body.run();
        } catch (RuntimeException | LinkageError e) {
            synchronized (warned) {
                if (!warned.add(what)) {
                    return;
                }
            }
            ServerMultiTool.LOGGER.error(
                    module.context().texts().get("statuscard.log.error", what, e.getClass().getSimpleName()), e);
        }
    }
}
