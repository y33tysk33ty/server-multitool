package servermultitool.mc.blocklog;

import java.time.Clock;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.EnderChestBlockEntity;
import net.minecraft.network.chat.Component;
import net.minecraftforge.server.permission.PermissionAPI;
import net.minecraftforge.event.entity.player.AttackEntityEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.event.entity.player.PlayerInteractEvent;
import net.minecraftforge.event.level.BlockEvent;
import net.minecraftforge.eventbus.api.Event;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import servermultitool.ServerMultiTool;
import servermultitool.core.blocklog.Debounce;
import servermultitool.core.blocklog.InspectQueries;
import servermultitool.core.blocklog.Position;
import servermultitool.core.blocklog.SearchQuery;
import servermultitool.mc.SmtPermissions;

/**
 * Inspect mode: while a player has it on, clicking a block shows its history instead of doing anything.
 * Left-click shows placed, broken and blown-up blocks at that spot; right-click on a container (including any
 * block with an item handler) shows what was put in and taken out, and on any other block the history of the
 * spot on the clicked side. The clicks, block
 * breaking, item use and entity interaction/attacks are cancelled so nothing is used, placed, broken or opened.
 *
 * <p>Turned off on logout, when Block Log stops, and when a click arrives from a player who no longer has the
 * lookup permission. Server thread only, except {@link #clear()}.
 */
final class InspectMode {
    /** Left-click fires again and again while the button is held; one lookup per player per this long. */
    private static final long LOOKUP_GAP_MILLIS = 500;

    private final BlockLogModule module;
    private final Clock clock;
    private final Set<UUID> inspecting = ConcurrentHashMap.newKeySet();
    private final Debounce debounce = new Debounce(LOOKUP_GAP_MILLIS);

    InspectMode(BlockLogModule module, Clock clock) {
        this.module = module;
        this.clock = clock;
    }

    /** Turns inspect mode on or off for the player; returns true when it is now on. */
    boolean toggle(UUID player) {
        if (inspecting.remove(player)) {
            debounce.forget(player);
            return false;
        }
        inspecting.add(player);
        return true;
    }

    void clear() {
        inspecting.clear();
        debounce.clear();
    }

    @SubscribeEvent(priority = EventPriority.HIGH)
    public void onLeftClick(PlayerInteractEvent.LeftClickBlock e) {
        try {
            ServerPlayer player = inspector(e.getEntity());
            if (player == null) {
                return;
            }
            e.setCanceled(true);
            lookup(player, e.getLevel(), InspectQueries.blockHistory(position(e.getLevel(), e.getPos())));
        } catch (RuntimeException | LinkageError ex) {
            warn("left-click", ex);
        }
    }

    @SubscribeEvent(priority = EventPriority.HIGH)
    public void onRightClick(PlayerInteractEvent.RightClickBlock e) {
        try {
            ServerPlayer player = inspector(e.getEntity());
            if (player == null) {
                return;
            }
            e.setCanceled(true);
            if (e.getHand() != InteractionHand.MAIN_HAND) {
                return; // the off-hand click of the same press; one lookup is enough
            }
            Level level = e.getLevel();
            BlockPos pos = e.getPos();
            SearchQuery q;
            if (isContainer(level.getBlockEntity(pos))) {
                q = InspectQueries.containerHistory(position(level, pos));
            } else {
                Direction face = e.getFace();
                q = InspectQueries.blockHistory(position(level, face == null ? pos : pos.relative(face)));
            }
            lookup(player, level, q);
        } catch (RuntimeException | LinkageError ex) {
            warn("right-click", ex);
        }
    }

    /** Creative players break blocks instantly; never let an inspecting player break anything. */
    @SubscribeEvent(priority = EventPriority.HIGH)
    public void onBreak(BlockEvent.BreakEvent e) {
        try {
            if (inspector(e.getPlayer()) != null) {
                e.setCanceled(true);
            }
        } catch (RuntimeException | LinkageError ex) {
            warn("block break", ex);
        }
    }

    /** Nothing is used, thrown or poured while inspecting (an item right-click is not a block click). */
    @SubscribeEvent(priority = EventPriority.HIGH)
    public void onUseItem(PlayerInteractEvent.RightClickItem e) {
        cancelFor(e.getEntity(), e);
    }

    @SubscribeEvent(priority = EventPriority.HIGH)
    public void onEntityInteract(PlayerInteractEvent.EntityInteract e) {
        cancelFor(e.getEntity(), e);
    }

    @SubscribeEvent(priority = EventPriority.HIGH)
    public void onEntityInteractAt(PlayerInteractEvent.EntityInteractSpecific e) {
        cancelFor(e.getEntity(), e);
    }

    @SubscribeEvent(priority = EventPriority.HIGH)
    public void onAttack(AttackEntityEvent e) {
        cancelFor(e.getEntity(), e);
    }

    private void cancelFor(Entity player, Event e) {
        try {
            if (inspector(player) != null) {
                e.setCanceled(true);
            }
        } catch (RuntimeException | LinkageError ex) {
            warn("interaction", ex);
        }
    }

    @SubscribeEvent
    public void onLogout(PlayerEvent.PlayerLoggedOutEvent e) {
        UUID id = e.getEntity().getUUID();
        inspecting.remove(id);
        debounce.forget(id);
        module.lastResults().remove(id.toString());
    }

    /** The player if inspecting; one who lost the lookup permission is switched off, told so, and not stopped. */
    private ServerPlayer inspector(Entity entity) {
        if (!(entity instanceof ServerPlayer p) || p.level().isClientSide() || !inspecting.contains(p.getUUID())) {
            return null;
        }
        if (!PermissionAPI.getPermission(p, SmtPermissions.BLOCKLOG_LOOKUP)) {
            if (inspecting.remove(p.getUUID())) {
                debounce.forget(p.getUUID());
                p.sendSystemMessage(Component.literal(module.texts().get("blocklog.inspect.offNoPermission")));
            }
            return null;
        }
        return p;
    }

    private void lookup(ServerPlayer player, Level level, SearchQuery q) {
        if (level.isClientSide() || !debounce.allow(player.getUUID(), clock.millis())) {
            return;
        }
        BlockLogCommands.inspectLookup(module, player, q);
    }

    /**
     * Container history for a Container block entity, an ender chest, or a block entity with an item handler on
     * any side (modded storage and machines; a pipe then shows its own, usually empty, container history);
     * anything else shows the spot history.
     */
    private static boolean isContainer(BlockEntity be) {
        return be instanceof Container || be instanceof EnderChestBlockEntity
                || (be != null && ContainerWatch.hasItemHandler(be));
    }

    private static Position position(Level level, BlockPos pos) {
        return new Position(level.dimension().location().toString(), pos.getX(), pos.getY(), pos.getZ());
    }

    private static void warn(String what, Throwable t) {
        ServerMultiTool.LOGGER.warn("Block Log inspect mode skipped a {} ({}).", what, t.getClass().getSimpleName(), t);
    }
}
