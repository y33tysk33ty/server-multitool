package servermultitool.mc.blocklog;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.items.IItemHandler;
import net.neoforged.neoforge.items.wrapper.InvWrapper;
import net.minecraft.core.registries.BuiltInRegistries;
import servermultitool.core.blocklog.ContentsHash;

/** The items of a container block as a rollback sees them: the slots it changes and their fingerprint. */
final class RollbackContainers {
    private RollbackContainers() {}

    /**
     * The block's own item handler (no side), or its vanilla inventory; null when it has neither. A chest (and
     * a trapped chest, or a mod's chest built on it) gives only its own half: NeoForge's chest handler covers both
     * halves of a double chest, but Block Log records and snapshots each half on its own, so a rollback must
     * put items into and take them out of the recorded half only.
     */
    static IItemHandler itemHandler(BlockEntity be) {
        if (be == null) {
            return null;
        }
        if (be instanceof ChestBlockEntity chest) {
            return new InvWrapper(chest);
        }
        IItemHandler h = handlerAt(be, null);
        if (h != null) {
            return h;
        }
        return be instanceof Container c ? new InvWrapper(c) : null;
    }

    /** The item handler the block offers on that side (null: no side), or null. */
    static IItemHandler handlerAt(BlockEntity be, Direction side) {
        return be.getLevel() == null ? null : be.getLevel().getCapability(Capabilities.ItemHandler.BLOCK,
                be.getBlockPos(), be.getBlockState(), be, side);
    }

    /** The fingerprint of what the block at that spot holds, or {@link ContentsHash#NONE} with no container. */
    static String contentsHash(ServerLevel level, BlockPos pos) {
        return contentsHash(level.getBlockState(pos).hasBlockEntity() ? level.getBlockEntity(pos) : null);
    }

    /** The fingerprint of what the block entity holds, slot by slot; {@link ContentsHash#NONE} with no container. */
    static String contentsHash(BlockEntity be) {
        IItemHandler h = itemHandler(be);
        if (h == null || be.getLevel() == null) {
            return ContentsHash.NONE;
        }
        List<ContentsHash.Slot> slots = new ArrayList<>(h.getSlots());
        for (int i = 0; i < h.getSlots(); i++) {
            ItemStack stack = h.getStackInSlot(i);
            if (stack.isEmpty()) {
                slots.add(ContentsHash.Slot.EMPTY);
                continue;
            }
            slots.add(new ContentsHash.Slot(String.valueOf(BuiltInRegistries.ITEM.getKey(stack.getItem())),
                    Nbt.details(stack, be.getLevel().registryAccess()), stack.getCount()));
        }
        return ContentsHash.of(slots);
    }
}
