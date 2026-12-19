package servermultitool.mc.blocklog;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.component.DataComponentPatch;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtOps;
import net.minecraft.world.item.ItemStack;
import servermultitool.core.blocklog.PayloadPolicy;

/** Saved block contents and item details as compressed bytes, and back. */
public final class Nbt {
    private Nbt() {}

    public static byte[] compress(CompoundTag tag) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        NbtIo.writeCompressed(tag, out);
        return out.toByteArray();
    }

    public static CompoundTag decompress(byte[] data) throws IOException {
        return NbtIo.readCompressed(new ByteArrayInputStream(data), NbtAccounter.unlimitedHeap());
    }

    /**
     * The tag compressed, or a zero-length array ("had contents, not kept") when that is larger than
     * {@code maxKB} kilobytes.
     */
    public static byte[] compressCapped(CompoundTag tag, int maxKB) throws IOException {
        return PayloadPolicy.capped(compress(tag), maxKB);
    }

    /**
     * The stack's details (the components it has beyond a plain item's) in a fixed form, so equal details give equal
     * text whatever order they were added in (the text form sorts keys at every level); null when it has none.
     * The count is not part of it. Details a mod cannot save all read as {@link #UNREADABLE}, which never equals a
     * plain item's.
     */
    static String details(ItemStack stack, HolderLookup.Provider registries) {
        DataComponentPatch patch = stack.getComponentsPatch();
        if (patch.isEmpty()) {
            return null;
        }
        try {
            String text = DataComponentPatch.CODEC.encodeStart(registries.createSerializationContext(NbtOps.INSTANCE),
                    patch).getOrThrow().getAsString();
            return text.equals("{}") ? null : text; // only details that are never saved
        } catch (RuntimeException e) {
            return UNREADABLE;
        }
    }

    private static final String UNREADABLE = "unreadable";

    /** {@link #details} as bytes; null when the stack has none. */
    static byte[] detailsKey(ItemStack stack, HolderLookup.Provider registries) {
        String details = details(stack, registries);
        return details == null ? null : details.getBytes(StandardCharsets.UTF_8);
    }
}
