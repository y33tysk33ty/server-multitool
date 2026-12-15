package servermultitool.core.blocklog;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import org.junit.jupiter.api.Test;
import servermultitool.core.blocklog.ContainerRecords.ItemKey;

class ContainerRecordsTest {
    private static final Actor ALEX = Actor.player(UUID.fromString("00000000-0000-0000-0000-000000000001"), "Alex");
    private static final String DIAMOND = "minecraft:diamond";

    private static final String SWORD = "minecraft:diamond_sword";

    /** Plain items (no details), keyed by id. */
    private static Map<ItemKey, Integer> keys(Map<String, Integer> byId) {
        Map<ItemKey, Integer> out = new HashMap<>();
        byId.forEach((id, n) -> out.put(new ItemKey(id, null), n));
        return out;
    }

    private static byte[] bytes(String s) {
        return s.getBytes(StandardCharsets.UTF_8);
    }

    private static List<BlockLogRecord> build(String detail, Map<String, Integer> before, Map<String, Integer> after,
            Map<String, Integer> playerBefore, Map<String, Integer> playerAfter) {
        return ContainerRecords.build(7L, "w", 2, 3, 4, ALEX, detail, keys(before), keys(after),
                keys(playerBefore), keys(playerAfter), null);
    }

    private static List<BlockLogRecord> chest(Map<String, Integer> before, Map<String, Integer> after,
            Map<String, Integer> playerBefore, Map<String, Integer> playerAfter) {
        return build("minecraft:chest", before, after, playerBefore, playerAfter);
    }

    private static BlockLogRecord rec(Action action, String item, int amount) {
        return new BlockLogRecord(7L, "w", 2, 3, 4, ALEX, action, item, amount, "minecraft:chest");
    }

    @Test
    void takenItemsBecomeTakeRecordsWithPositiveAmount() {
        List<BlockLogRecord> records = ContainerRecords.build(1000L, "minecraft:overworld", 1, 64, -3, ALEX,
                "minecraft:chest", keys(Map.of(DIAMOND, 32)), Map.of(), Map.of(), keys(Map.of(DIAMOND, 32)), null);
        assertEquals(List.of(new BlockLogRecord(1000L, "minecraft:overworld", 1, 64, -3, ALEX,
                Action.CONTAINER_TAKE, DIAMOND, 32, "minecraft:chest")), records);
    }

    @Test
    void addedItemsBecomePutRecords() {
        List<BlockLogRecord> records = ContainerRecords.build(5L, "minecraft:the_nether", 0, 0, 0, ALEX,
                ContainerRecords.ENDER, keys(Map.of(DIAMOND, 3)), keys(Map.of(DIAMOND, 35)),
                keys(Map.of(DIAMOND, 32)), Map.of(), null);
        assertEquals(List.of(new BlockLogRecord(5L, "minecraft:the_nether", 0, 0, 0, ALEX,
                Action.CONTAINER_PUT, DIAMOND, 32, "ender")), records);
    }

    @Test
    void oneRecordPerChangedItemSortedByItemId() {
        List<BlockLogRecord> records = chest(
                Map.of("minecraft:oak_log", 1, "minecraft:dirt", 10, "minecraft:stone", 64),
                Map.of("minecraft:oak_log", 6, "minecraft:stone", 64, "minecraft:apple", 2),
                Map.of("minecraft:oak_log", 5, "minecraft:apple", 2),
                Map.of("minecraft:dirt", 10));
        assertEquals(List.of(
                rec(Action.CONTAINER_PUT, "minecraft:apple", 2),
                rec(Action.CONTAINER_TAKE, "minecraft:dirt", 10),
                rec(Action.CONTAINER_PUT, "minecraft:oak_log", 5)), records);
    }

    @Test
    void shufflingGivesNoRecords() {
        Map<String, Integer> same = Map.of("minecraft:stone", 64);
        assertTrue(chest(same, same, same, same).isEmpty());
    }

    @Test
    void hopperAddingWhilePlayerIdleGivesNothing() {
        assertTrue(chest(Map.of(), Map.of("minecraft:iron_ingot", 5), Map.of(), Map.of()).isEmpty());
    }

    @Test
    void hopperDrainingWhilePlayerIdleGivesNothing() {
        assertTrue(chest(Map.of(DIAMOND, 5), Map.of(), Map.of(), Map.of()).isEmpty());
    }

    @Test
    void playerPutWhileHopperAddsIsOnlyWhatThePlayerPut() {
        assertEquals(List.of(rec(Action.CONTAINER_PUT, DIAMOND, 10)),
                chest(Map.of(), Map.of(DIAMOND, 15), Map.of(DIAMOND, 10), Map.of()));
    }

    @Test
    void playerTakeWhileAnotherPlayerTakesIsOnlyWhatThisPlayerTook() {
        assertEquals(List.of(rec(Action.CONTAINER_TAKE, DIAMOND, 32)),
                chest(Map.of(DIAMOND, 64), Map.of(DIAMOND, 27), Map.of(), Map.of(DIAMOND, 32)));
    }

    @Test
    void putIsBoundedByTheContainerChangeWhenThePlayerAlsoDroppedSome() {
        // put 10 into the chest and threw 5 more on the ground
        assertEquals(List.of(rec(Action.CONTAINER_PUT, DIAMOND, 10)),
                chest(Map.of(), Map.of(DIAMOND, 10), Map.of(DIAMOND, 15), Map.of()));
    }

    @Test
    void takeIsBoundedByWhatThePlayerKept() {
        // took 10 from the chest and threw 4 of them on the ground
        assertEquals(List.of(rec(Action.CONTAINER_TAKE, DIAMOND, 6)),
                chest(Map.of(DIAMOND, 10), Map.of(), Map.of(), Map.of(DIAMOND, 6)));
    }

    @Test
    void containerAndPlayerGrowingTogetherGivesNothing() {
        assertTrue(chest(Map.of(), Map.of(DIAMOND, 5), Map.of(), Map.of(DIAMOND, 5)).isEmpty());
    }

    @Test
    void onlyThePlayerChangingGivesNothing() {
        // picked up 8 from the ground and dropped 3 others; the chest did not change
        assertTrue(chest(Map.of(DIAMOND, 4), Map.of(DIAMOND, 4), Map.of("minecraft:dirt", 3),
                Map.of(DIAMOND, 8)).isEmpty());
    }

    @Test
    void enderMarkerIsExactlyEnder() {
        assertEquals("ender", ContainerRecords.ENDER);
    }

    @Test
    void differentlyEnchantedSwordsBecomeSeparateRecords() {
        ItemKey sharp = new ItemKey(SWORD, bytes("{Enchantments:[{id:\"minecraft:sharpness\",lvl:5s}]}"));
        ItemKey smite = new ItemKey(SWORD, bytes("{Enchantments:[{id:\"minecraft:smite\",lvl:5s}]}"));
        Function<ItemKey, byte[]> payloadOf = k -> k == sharp ? bytes("sharp-item") : bytes("smite-item");
        List<BlockLogRecord> records = ContainerRecords.build(7L, "w", 2, 3, 4, ALEX, "minecraft:chest",
                Map.of(), Map.of(sharp, 1, smite, 1), Map.of(sharp, 1, smite, 1), Map.of(), payloadOf);
        assertEquals(2, records.size());
        for (BlockLogRecord r : records) {
            assertEquals(Action.CONTAINER_PUT, r.action());
            assertEquals(SWORD, r.target());
            assertEquals(1, r.amount());
            assertEquals(PayloadRule.IF_NOT_OWNER, r.payloadRule());
        }
        // sorted by details: "...sharpness..." before "...smite...", each with its own item
        assertArrayEquals(bytes("sharp-item"), records.get(0).payload());
        assertArrayEquals(bytes("smite-item"), records.get(1).payload());
    }

    @Test
    void sameItemSameDetailsMergeAsBefore() {
        // equal details from separate snapshots are separate arrays: still one item
        ItemKey inChest = new ItemKey(SWORD, bytes("{Damage:3}"));
        ItemKey inPlayer = new ItemKey(SWORD, bytes("{Damage:3}"));
        assertEquals(inChest, inPlayer);
        assertEquals(inChest.hashCode(), inPlayer.hashCode());
        List<BlockLogRecord> records = ContainerRecords.build(7L, "w", 2, 3, 4, ALEX, "minecraft:chest",
                Map.of(inChest, 2), Map.of(), Map.of(), Map.of(inPlayer, 2), k -> bytes("item"));
        assertEquals(1, records.size());
        BlockLogRecord r = records.get(0);
        assertEquals(Action.CONTAINER_TAKE, r.action());
        assertEquals(SWORD, r.target());
        assertEquals(2, r.amount());
        assertArrayEquals(bytes("item"), r.payload());
        assertEquals(PayloadRule.IF_NOT_OWNER, r.payloadRule());
    }

    @Test
    void itemWithDetailsDiffersFromThePlainItem() {
        assertNotEquals(new ItemKey(SWORD, null), new ItemKey(SWORD, bytes("{Damage:3}")));
        assertEquals(new ItemKey(SWORD, null), new ItemKey(SWORD, null));
    }

    @Test
    void withoutPayloadsRecordsCarryNoneLikeTheEnderChest() {
        BlockLogRecord r = build(ContainerRecords.ENDER, Map.of(), Map.of(DIAMOND, 1), Map.of(DIAMOND, 1),
                Map.of()).get(0);
        assertNull(r.payload());
        assertEquals(PayloadRule.NONE, r.payloadRule());
    }

    @Test
    void aMissingPayloadForOneItemLeavesThatRecordWithout() {
        BlockLogRecord r = ContainerRecords.build(7L, "w", 2, 3, 4, ALEX, "minecraft:chest", Map.of(),
                keys(Map.of(DIAMOND, 1)), keys(Map.of(DIAMOND, 1)), Map.of(), k -> null).get(0);
        assertNull(r.payload());
        assertEquals(PayloadRule.NONE, r.payloadRule());
    }
}
