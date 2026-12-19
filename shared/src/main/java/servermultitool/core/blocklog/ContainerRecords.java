package servermultitool.core.blocklog;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * Turns item totals at screen open and close into put/take records. Only what the player can have moved
 * themselves is credited: an item counts as put only as far as the container gained it and the player lost
 * it, and as taken only as far as the container lost it and the player gained it. Hoppers, pipes or a second
 * player changing the same container are therefore not credited to this player.
 */
public final class ContainerRecords {
    /** The {@code detail} of records for a player's own ender chest. */
    public static final String ENDER = "ender";

    private ContainerRecords() {}

    /**
     * One kind of item: its id plus its details (the item's saved tag in a fixed text form), so two
     * differently enchanted swords are two kinds. The count is not part of it. Equal when the id and the
     * detail bytes are equal.
     *
     * @param nbtOrNull the item's details, or null when it has none
     */
    public record ItemKey(String id, byte[] nbtOrNull) implements Comparable<ItemKey> {
        @Override
        public boolean equals(Object o) {
            return o instanceof ItemKey k && id.equals(k.id) && Arrays.equals(nbtOrNull, k.nbtOrNull);
        }

        @Override
        public int hashCode() {
            return 31 * id.hashCode() + Arrays.hashCode(nbtOrNull);
        }

        /** By id, then by details (none first); consistent with {@link #equals}. */
        @Override
        public int compareTo(ItemKey o) {
            int c = id.compareTo(o.id);
            return c != 0 ? c : Arrays.compare(nbtOrNull, o.nbtOrNull);
        }

        @Override
        public String toString() {
            return nbtOrNull == null ? id : id + "+" + nbtOrNull.length + "b";
        }
    }

    /**
     * One record per kind of item the player moved, sorted by item id (then details):
     * {@link Action#CONTAINER_PUT} for {@code min(container gain, player loss)}, {@link Action#CONTAINER_TAKE}
     * for {@code min(container loss, player gain)}; nothing when the two did not move in opposite directions.
     *
     * @param detail the container block's id, or {@link #ENDER} for the player's own ender chest
     * @param before container totals at open
     * @param after container totals at close
     * @param playerBefore the player's totals at open (inventory, armor, offhand and the item on the cursor)
     * @param playerAfter the player's totals at close
     * @param payloadOf the saved single item for a kind, kept unless the player placed the container
     *     ({@link PayloadRule#IF_NOT_OWNER}); null for no payloads at all (ender chest, saving off). A kind
     *     it returns null for gets a record without payload.
     */
    public static List<BlockLogRecord> build(long timeMillis, String world, int x, int y, int z, Actor actor,
            String detail, Map<ItemKey, Integer> before, Map<ItemKey, Integer> after,
            Map<ItemKey, Integer> playerBefore, Map<ItemKey, Integer> playerAfter,
            Function<ItemKey, byte[]> payloadOf) {
        Map<ItemKey, Integer> player = ContainerDiff.between(playerBefore, playerAfter);
        List<BlockLogRecord> records = new ArrayList<>();
        for (Map.Entry<ItemKey, Integer> change : ContainerDiff.between(before, after).entrySet()) {
            int dc = change.getValue();
            int dp = player.getOrDefault(change.getKey(), 0);
            Action action;
            int amount;
            if (dc > 0 && dp < 0) {
                action = Action.CONTAINER_PUT;
                amount = Math.min(dc, -dp);
            } else if (dc < 0 && dp > 0) {
                action = Action.CONTAINER_TAKE;
                amount = Math.min(-dc, dp);
            } else {
                continue;
            }
            byte[] payload = payloadOf == null ? null : payloadOf.apply(change.getKey());
            records.add(new BlockLogRecord(timeMillis, world, x, y, z, actor, action, change.getKey().id(), amount,
                    detail, "", payload, payload == null ? PayloadRule.NONE : PayloadRule.IF_NOT_OWNER, 0));
        }
        return records;
    }
}
