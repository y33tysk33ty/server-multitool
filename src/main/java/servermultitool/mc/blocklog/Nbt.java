package servermultitool.mc.blocklog;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtIo;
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
        return NbtIo.readCompressed(new ByteArrayInputStream(data));
    }

    /**
     * The tag compressed, or a zero-length array ("had contents, not kept") when that is larger than
     * {@code maxKB} kilobytes.
     */
    public static byte[] compressCapped(CompoundTag tag, int maxKB) throws IOException {
        return PayloadPolicy.capped(compress(tag), maxKB);
    }

    /**
     * The stack's details (its tag) in a fixed form, so equal details give equal bytes whatever order
     * their keys were added in (the text form sorts compound keys); null when it has none. The count is
     * not part of it.
     */
    static byte[] detailsKey(ItemStack stack) {
        CompoundTag tag = stack.getTag();
        return tag == null ? null : tag.getAsString().getBytes(StandardCharsets.UTF_8);
    }
}
