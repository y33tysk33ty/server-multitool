package servermultitool.mc.blocklog;

import java.time.Clock;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.CompoundContainer;
import net.minecraft.world.Container;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.PlayerEnderChestContainer;
import net.minecraft.world.inventory.ResultContainer;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.EnderChestBlockEntity;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.player.PlayerContainerEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.items.IItemHandler;
import net.neoforged.neoforge.items.SlotItemHandler;
import net.neoforged.neoforge.items.wrapper.InvWrapper;
import net.neoforged.neoforge.items.wrapper.PlayerArmorInvWrapper;
import net.neoforged.neoforge.items.wrapper.PlayerInvWrapper;
import net.neoforged.neoforge.items.wrapper.PlayerMainInvWrapper;
import net.neoforged.neoforge.items.wrapper.PlayerOffhandInvWrapper;
import net.minecraft.core.registries.BuiltInRegistries;
import servermultitool.ServerMultiTool;
import servermultitool.core.blocklog.Actor;
import servermultitool.core.blocklog.BlockLogRecord;
import servermultitool.core.blocklog.BlockLogSettings;
import servermultitool.core.blocklog.BlockLogWriter;
import servermultitool.core.blocklog.ContainerRecords;
import servermultitool.core.blocklog.ContainerRecords.ItemKey;

/**
 * Records what a player put into or took out of a block's inventory (chests, barrels, furnaces, modded storage
 * and machines) or their own ender chest. The screen counts only if it opened right after the player
 * right-clicked such a block; crafting tables, anvils, item backpacks and entity inventories are ignored.
 *
 * <p>The container's slots are counted by item (id plus details such as enchantments, so differently enchanted
 * swords count apart) when the screen opens and again when it ends, and the net
 * change is recorded at the clicked block. The player's own items are counted too, so only what moved between
 * the player and the container is credited to them (see {@link ContainerRecords}), not hopper or pipe moves or
 * a second player using the same container. Each record carries that item, one of it with all its details, as
 * its payload (not for the ender chest, nor when saving contents is off); the writer keeps it unless the player
 * placed the container. A screen ends on close, on opening another screen, on logout, death
 * or dimension change, or when Block Log stops; each open screen is recorded at most once and then forgotten.
 * Server thread only, except {@link #flushAll()}.
 */
final class ContainerWatch {
    /** How many server ticks after a right-click a screen may open and still belong to the clicked block. */
    private static final int CLICK_WINDOW_TICKS = 2;

    private final BlockLogModule module;
    private final Clock clock;
    private final Set<String> warned = ConcurrentHashMap.newKeySet();
    /** The last block each player right-clicked; replaced by the next click, taken by the next screen. */
    private final Map<UUID, Click> clicks = new ConcurrentHashMap<>();
    /** Open container screens being watched, one per player. */
    private final Map<UUID, Watched> open = new ConcurrentHashMap<>();

    private record Click(ServerLevel level, BlockPos pos, int tick) {}

    private record Watched(ServerPlayer player, AbstractContainerMenu menu, Actor actor, String world,
            BlockPos pos, String detail, List<Slot> slots, Map<ItemKey, Integer> before,
            Map<ItemKey, Integer> playerBefore) {}

    ContainerWatch(BlockLogModule module, Clock clock) {
        this.module = module;
        this.clock = clock;
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public void onRightClickBlock(PlayerInteractEvent.RightClickBlock e) {
        try {
            if (e.isCanceled() || !(e.getEntity() instanceof ServerPlayer player) || player instanceof FakePlayer
                    || !(e.getLevel() instanceof ServerLevel level)) {
                return;
            }
            clicks.put(player.getUUID(), new Click(level, e.getPos().immutable(), player.server.getTickCount()));
        } catch (Throwable t) {
            warn("container click", t);
        }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public void onOpen(PlayerContainerEvent.Open e) {
        try {
            if (!(e.getEntity() instanceof ServerPlayer player) || player instanceof FakePlayer) {
                return;
            }
            UUID id = player.getUUID();
            emit(open.remove(id)); // a screen that ended without a close event
            Click click = clicks.remove(id);
            if (click == null || click.level() != player.level()
                    || player.server.getTickCount() - click.tick() > CLICK_WINDOW_TICKS) {
                return;
            }
            if (!enabled()) {
                return;
            }
            String world = BlockLogListener.world(click.level());
            if (world == null || ignored(world)) {
                return;
            }
            Watched w = watch(player, e.getContainer(), click.level(), click.pos(), world);
            if (w != null) {
                open.put(id, w);
            }
        } catch (Throwable t) {
            warn("container open", t);
        }
    }

    /** The snapshot for this screen, or null when it does not belong to the clicked block. */
    private static Watched watch(ServerPlayer player, AbstractContainerMenu menu, ServerLevel level, BlockPos pos,
            String world) {
        BlockEntity be = level.getBlockEntity(pos);
        if (be == null) {
            return null;
        }
        List<Slot> slots = new ArrayList<>();
        String detail;
        if (be instanceof EnderChestBlockEntity) {
            PlayerEnderChestContainer ender = player.getEnderChestInventory();
            for (Slot s : menu.slots) {
                if (s.container == ender) {
                    slots.add(s);
                }
            }
            detail = ContainerRecords.ENDER;
        } else {
            IItemHandler itemHandler = RollbackContainers.handlerAt(be, null);
            if (be instanceof Container c) {
                for (Slot s : menu.slots) {
                    // a crafter's result slot only shows what it would make
                    if (!playerSlot(s) && !(s.container instanceof ResultContainer)) {
                        slots.add(s);
                    }
                }
                if (!showsContainer(slots, c, itemHandler)) {
                    return null; // some other screen opened right after the click
                }
            } else if (hasItemHandler(be)) {
                // not a Container: machines use their own slot classes (not the block's handler), so every
                // non-player slot of a screen that opened right after the click counts; what is recorded is
                // still bounded by the change in the player's own inventory
                for (Slot s : menu.slots) {
                    if (!playerSlot(s)) {
                        slots.add(s);
                    }
                }
            } else {
                return null;
            }
            detail = BlockLogListener.blockId(level.getBlockState(pos));
        }
        if (slots.isEmpty()) {
            return null;
        }
        Actor actor = Actor.player(player.getUUID(), BlockLogListener.name(player));
        return new Watched(player, menu, actor, world, pos, detail, List.copyOf(slots), count(slots, player.registryAccess(), null),
                playerCount(player, menu, null));
    }

    /**
     * True when a slot shows the block's own inventory: directly, as one half of a double chest, or through an
     * item handler slot whose handler is the block's own item handler or a wrapper of its inventory (modded
     * blocks that are a {@link Container} but whose screens use item handler slots). A backpack or other
     * screen opened right after the click has none of these.
     */
    private static boolean showsContainer(List<Slot> slots, Container c, IItemHandler ownHandler) {
        for (Slot s : slots) {
            if (isContainer(s.container, c)) {
                return true;
            }
            if (s instanceof SlotItemHandler h) {
                IItemHandler handler = h.getItemHandler();
                if ((ownHandler != null && handler == ownHandler)
                        || (handler instanceof InvWrapper inv && isContainer(inv.getInv(), c))) {
                    return true;
                }
            }
        }
        return false;
    }

    /** True when the block entity exposes an item handler on any side or with no side. */
    static boolean hasItemHandler(BlockEntity be) {
        if (RollbackContainers.handlerAt(be, null) != null) {
            return true;
        }
        for (Direction side : Direction.values()) {
            if (RollbackContainers.handlerAt(be, side) != null) {
                return true;
            }
        }
        return false;
    }

    private static boolean isContainer(Container shown, Container c) {
        return shown == c || (shown instanceof CompoundContainer both && both.contains(c));
    }

    /** A slot of the player's own inventory, directly or through one of NeoForge's player wrappers. */
    private static boolean playerSlot(Slot s) {
        if (s.container instanceof Inventory) {
            return true;
        }
        if (s instanceof SlotItemHandler h) {
            IItemHandler handler = h.getItemHandler();
            return handler instanceof PlayerInvWrapper || handler instanceof PlayerMainInvWrapper
                    || handler instanceof PlayerArmorInvWrapper || handler instanceof PlayerOffhandInvWrapper
                    || (handler instanceof InvWrapper inv && inv.getInv() instanceof Inventory);
        }
        return false;
    }

    private static Map<ItemKey, Integer> count(List<Slot> slots, HolderLookup.Provider registries,
            Map<ItemKey, ItemStack> samples) {
        List<ItemStack> stacks = new ArrayList<>(slots.size());
        for (Slot s : slots) {
            stacks.add(s.getItem());
        }
        return countStacks(stacks, registries, samples);
    }

    /** The player's own items: main inventory, armor, offhand and the item held on the cursor. */
    private static Map<ItemKey, Integer> playerCount(ServerPlayer player, AbstractContainerMenu menu,
            Map<ItemKey, ItemStack> samples) {
        Inventory inv = player.getInventory();
        List<ItemStack> stacks = new ArrayList<>(inv.getContainerSize() + 1);
        for (int i = 0; i < inv.getContainerSize(); i++) {
            stacks.add(inv.getItem(i));
        }
        stacks.add(menu.getCarried());
        return countStacks(stacks, player.registryAccess(), samples);
    }

    /**
     * Totals per kind of item; empty stacks are skipped. When {@code seen} is not null, the first stack of each
     * kind is noted in it (the live stack, not a copy: only good until the game changes it).
     */
    private static Map<ItemKey, Integer> countStacks(List<ItemStack> stacks, HolderLookup.Provider registries,
            Map<ItemKey, ItemStack> seen) {
        Map<ItemKey, Integer> totals = new HashMap<>();
        for (ItemStack stack : stacks) {
            if (stack.isEmpty()) {
                continue;
            }
            ItemKey key = new ItemKey(BlockLogListener.id(BuiltInRegistries.ITEM.getKey(stack.getItem())),
                    Nbt.detailsKey(stack, registries));
            totals.merge(key, stack.getCount(), Integer::sum);
            if (seen != null) {
                seen.putIfAbsent(key, stack);
            }
        }
        return totals;
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public void onClose(PlayerContainerEvent.Close e) {
        end(e.getEntity().getUUID(), "container close");
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public void onLogout(PlayerEvent.PlayerLoggedOutEvent e) {
        UUID id = e.getEntity().getUUID();
        clicks.remove(id);
        end(id, "container logout");
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public void onDimensionChange(PlayerEvent.PlayerChangedDimensionEvent e) {
        end(e.getEntity().getUUID(), "container dimension change");
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public void onDeath(LivingDeathEvent e) {
        if (!e.isCanceled() && e.getEntity() instanceof ServerPlayer player) {
            end(player.getUUID(), "container death");
        }
    }

    /** Records every screen still open and forgets all clicks; for when Block Log stops. */
    void flushAll() {
        clicks.clear();
        for (UUID id : List.copyOf(open.keySet())) {
            end(id, "container stop");
        }
    }

    private void end(UUID id, String handler) {
        try {
            emit(open.remove(id));
        } catch (Throwable t) {
            warn(handler, t);
        }
    }

    /** Only the caller that removed the snapshot from {@link #open} gets here with it, so it is recorded once. */
    private void emit(Watched w) {
        if (w == null || !enabled() || ignored(w.world())) {
            return;
        }
        BlockLogSettings s = module.settings();
        // a put kind is in the container at close and a take kind in the player's items, so the stacks seen now
        // cover every record; only kinds that become records are copied and saved, right here
        Map<ItemKey, ItemStack> seen = new HashMap<>();
        Map<ItemKey, Integer> after = count(w.slots(), w.player().registryAccess(), seen);
        Map<ItemKey, Integer> playerAfter = playerCount(w.player(), w.menu(), seen);
        Function<ItemKey, byte[]> payloadOf = ContainerRecords.ENDER.equals(w.detail()) || !s.saveContents() ? null
                : key -> itemPayload(seen.get(key), w.player().registryAccess(), s.contentsMaxKBPerBlock());
        List<BlockLogRecord> records = ContainerRecords.build(clock.millis(), w.world(), w.pos().getX(),
                w.pos().getY(), w.pos().getZ(), w.actor(), w.detail(), w.before(), after, w.playerBefore(),
                playerAfter, payloadOf);
        BlockLogWriter writer = module.writer();
        if (writer != null && !records.isEmpty()) {
            writer.offerAll(records);
        }
    }

    /**
     * One of the item with all its details, compressed (a zero-length marker when over the per-block cap);
     * null when there is no copy of it or saving it fails.
     */
    private byte[] itemPayload(ItemStack stack, HolderLookup.Provider registries, int maxKB) {
        if (stack == null || stack.isEmpty()) {
            return null;
        }
        try {
            return Nbt.compressCapped((CompoundTag) stack.copyWithCount(1).save(registries), maxKB);
        } catch (Throwable t) {
            warn("container item details", t);
            return null;
        }
    }

    private boolean enabled() {
        return module.recording() && module.settings().logContainers();
    }

    private boolean ignored(String world) {
        BlockLogSettings s = module.settings();
        return s.ignoredWorlds().contains(world);
    }

    private void warn(String handler, Throwable t) {
        if (warned.add(handler)) {
            ServerMultiTool.LOGGER.warn("Block Log {} recording failed ({}); the game goes on and further "
                    + "failures here are not logged.", handler, t.getClass().getSimpleName(), t);
        }
    }
}
