package servermultitool.core.blocklog;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;

/**
 * A short fingerprint of what a container holds, slot by slot, so undo can tell whether hoppers, pipes or
 * storage mods moved items after a rollback (those moves are not logged). Equal contents in the same slots
 * always give the same text.
 */
public final class ContentsHash {
    /** The fingerprint of a spot with no item container. */
    public static final String NONE = "";

    private ContentsHash() {}

    /**
     * One slot.
     *
     * @param itemId the item id
     * @param tag the item's details as text, or null/empty for none
     * @param count how many; a count of zero or less is an empty slot
     */
    public record Slot(String itemId, String tag, int count) {
        public static final Slot EMPTY = new Slot("minecraft:air", null, 0);
    }

    /**
     * What a rollback left in a container, and what was there before it first changed the spot.
     *
     * @param before the fingerprint before the rollback, or {@link #NONE}
     * @param left the fingerprint when the rollback finished its last step there, or {@link #NONE}
     */
    public record Check(Position pos, String before, String left) {
        /**
         * True when the contents now are still as the rollback left them, or already back as they were before
         * it (an earlier undo that stopped put them back); anything else was changed after the rollback.
         */
        public boolean unchanged(String now) {
            return now.equals(left) || now.equals(before);
        }
    }

    /** The fingerprint of these slots, in slot order (never {@link #NONE}, even for no slots). */
    public static String of(List<Slot> slots) {
        MessageDigest md = sha256();
        putInt(md, slots.size());
        for (Slot s : slots) {
            if (s.count() <= 0) {
                putInt(md, 0);
                continue;
            }
            putInt(md, s.count());
            putText(md, s.itemId());
            putText(md, s.tag() == null ? "" : s.tag());
        }
        return HexFormat.of().formatHex(md.digest());
    }

    private static void putText(MessageDigest md, String text) {
        byte[] b = text.getBytes(StandardCharsets.UTF_8);
        putInt(md, b.length); // the length first, so text can't run into the next field
        md.update(b);
    }

    private static void putInt(MessageDigest md, int n) {
        md.update(new byte[] {(byte) (n >>> 24), (byte) (n >>> 16), (byte) (n >>> 8), (byte) n});
    }

    private static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is part of every Java runtime", e);
        }
    }
}
