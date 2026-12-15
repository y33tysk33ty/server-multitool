package servermultitool.mc;

import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.core.BlockPos;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.MenuType;
import net.minecraftforge.common.util.FakePlayer;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.player.AttackEntityEvent;
import net.minecraftforge.event.entity.player.PlayerContainerEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.event.entity.player.PlayerInteractEvent;
import net.minecraftforge.event.level.BlockEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import servermultitool.ServerMultiTool;
import servermultitool.core.activity.ActivityEntry;
import servermultitool.core.activity.ActivityType;

/** Turns Forge player events into {@link ActivityEntry} records. Never throws into the game. */
public final class ActivityListener {
    private final Set<String> warned = ConcurrentHashMap.newKeySet();
    private int tickCounter;

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public void onPlace(BlockEvent.EntityPlaceEvent e) {
        try {
            if (e.getEntity() instanceof ServerPlayer p && real(p)) {
                record(p, ActivityType.BLOCK_PLACE, id(ForgeRegistries.BLOCKS.getKey(e.getPlacedBlock().getBlock())),
                        e.getPos());
            }
        } catch (Throwable t) {
            warn("onPlace", t);
        }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public void onBreak(BlockEvent.BreakEvent e) {
        try {
            if (e.getPlayer() instanceof ServerPlayer p && real(p)) {
                record(p, ActivityType.BLOCK_BREAK, id(ForgeRegistries.BLOCKS.getKey(e.getState().getBlock())),
                        e.getPos());
            }
        } catch (Throwable t) {
            warn("onBreak", t);
        }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public void onUseBlock(PlayerInteractEvent.RightClickBlock e) {
        try {
            if (e.getHand() == InteractionHand.MAIN_HAND && e.getEntity() instanceof ServerPlayer p && real(p)) {
                BlockPos pos = e.getPos();
                record(p, ActivityType.USE_BLOCK,
                        id(ForgeRegistries.BLOCKS.getKey(e.getLevel().getBlockState(pos).getBlock())), pos);
            }
        } catch (Throwable t) {
            warn("onUseBlock", t);
        }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public void onUseEntity(PlayerInteractEvent.EntityInteract e) {
        try {
            if (e.getHand() == InteractionHand.MAIN_HAND && e.getEntity() instanceof ServerPlayer p && real(p)) {
                Entity target = e.getTarget();
                record(p, ActivityType.USE_ENTITY, id(ForgeRegistries.ENTITY_TYPES.getKey(target.getType())),
                        target.blockPosition());
            }
        } catch (Throwable t) {
            warn("onUseEntity", t);
        }
    }

    @SubscribeEvent
    public void onOpenContainer(PlayerContainerEvent.Open e) {
        try {
            if (e.getEntity() instanceof ServerPlayer p && real(p)) {
                record(p, ActivityType.OPEN_CONTAINER, menuName(e.getContainer()), p.blockPosition());
            }
        } catch (Throwable t) {
            warn("onOpenContainer", t);
        }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public void onUseItem(PlayerInteractEvent.RightClickItem e) {
        try {
            if (e.getHand() == InteractionHand.MAIN_HAND && e.getEntity() instanceof ServerPlayer p && real(p)) {
                record(p, ActivityType.USE_ITEM, id(ForgeRegistries.ITEMS.getKey(e.getItemStack().getItem())),
                        p.blockPosition());
            }
        } catch (Throwable t) {
            warn("onUseItem", t);
        }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public void onAttack(AttackEntityEvent e) {
        try {
            if (e.getEntity() instanceof ServerPlayer p && real(p)) {
                Entity target = e.getTarget();
                record(p, ActivityType.ATTACK_ENTITY, id(ForgeRegistries.ENTITY_TYPES.getKey(target.getType())),
                        target.blockPosition());
            }
        } catch (Throwable t) {
            warn("onAttack", t);
        }
    }

    @SubscribeEvent
    public void onChangeDimension(PlayerEvent.PlayerChangedDimensionEvent e) {
        try {
            if (e.getEntity() instanceof ServerPlayer p && real(p)) {
                record(p, ActivityType.CHANGE_DIMENSION, e.getTo().location().toString(), p.blockPosition());
            }
        } catch (Throwable t) {
            warn("onChangeDimension", t);
        }
    }

    @SubscribeEvent
    public void onLogin(PlayerEvent.PlayerLoggedInEvent e) {
        try {
            if (e.getEntity() instanceof ServerPlayer p && real(p)) {
                record(p, ActivityType.LOGIN, "", p.blockPosition());
            }
        } catch (Throwable t) {
            warn("onLogin", t);
        }
    }

    @SubscribeEvent
    public void onLogout(PlayerEvent.PlayerLoggedOutEvent e) {
        try {
            if (e.getEntity() instanceof ServerPlayer p && real(p)) {
                var rt = ServerMultiTool.runtime();
                if (rt.isPresent()) {
                    record(p, ActivityType.LOGOUT, "", p.blockPosition());
                    rt.get().presence().remove(p.getUUID());
                }
            }
        } catch (Throwable t) {
            warn("onLogout", t);
        }
    }

    @SubscribeEvent
    public void onServerTick(TickEvent.ServerTickEvent e) {
        if (e.phase != TickEvent.Phase.END) {
            return;
        }
        try {
            var rt = ServerMultiTool.runtime();
            if (rt.isEmpty()) {
                return;
            }
            if (++tickCounter < rt.get().settings().positionSampleTicks()) {
                return;
            }
            tickCounter = 0;
            long now = System.currentTimeMillis();
            List<ServerPlayer> players = rt.get().server().getPlayerList().getPlayers();
            for (int i = 0; i < players.size(); i++) {
                ServerPlayer p = players.get(i);
                if (!real(p)) {
                    continue;
                }
                BlockPos pos = p.blockPosition();
                record(p, ActivityType.POSITION, "", pos);
                rt.get().presence().update(p.getUUID(), dimension(p), pos.getX(), pos.getZ(), now);
            }
        } catch (Throwable t) {
            warn("onServerTick", t);
        }
    }

    private static boolean real(Player p) {
        return !(p instanceof FakePlayer);
    }

    private static String dimension(ServerPlayer p) {
        return p.level().dimension().location().toString();
    }

    private static String id(ResourceLocation key) {
        return key == null ? "unknown" : key.toString();
    }

    private static String menuName(AbstractContainerMenu menu) {
        try {
            MenuType<?> type = menu.getType();
            ResourceLocation key = ForgeRegistries.MENU_TYPES.getKey(type);
            if (key != null) {
                return key.toString();
            }
        } catch (UnsupportedOperationException ignored) {
            // menu has no registered type: fall back to the class name
        }
        return menu.getClass().getSimpleName();
    }

    private static void record(ServerPlayer p, ActivityType type, String target, BlockPos pos) {
        var rt = ServerMultiTool.runtime();
        if (rt.isEmpty()) {
            return;
        }
        rt.get().history().record(new ActivityEntry(p.getUUID(), p.getGameProfile().getName(), type, target,
                dimension(p), pos.getX(), pos.getY(), pos.getZ(), System.currentTimeMillis()));
    }

    /**
     * Logs the first failure of each handler with its stack trace, then stays quiet for that handler. These paths
     * never handle the Discord webhook URL, so the full exception is safe to log.
     */
    private void warn(String handler, Throwable t) {
        if (warned.add(handler)) {
            ServerMultiTool.LOGGER.warn("Activity handler {} failed ({}); further failures of it are not logged.",
                    handler, t.getClass().getSimpleName(), t);
        }
    }
}
