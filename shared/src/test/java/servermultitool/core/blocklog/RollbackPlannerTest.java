package servermultitool.core.blocklog;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import org.junit.jupiter.api.Test;
import servermultitool.core.blocklog.RollbackStep.AddItems;
import servermultitool.core.blocklog.RollbackStep.RemoveItems;
import servermultitool.core.blocklog.RollbackStep.SetBlock;

class RollbackPlannerTest {
    private static final Actor STEVE = new Actor("steve-key", "Steve");
    private static final Actor ALEX = new Actor("alex-key", "Alex");
    private static final Function<StoredRecord, Optional<String>> NOBODY = r -> Optional.empty();
    private static final Position P = new Position("w", 1, 2, 3);

    private static StoredRecord rec(long id, Actor who, Action action, String target, int amount, String detail,
            String extra, boolean hasPayload, boolean dropped) {
        return new StoredRecord(id,
                new BlockLogRecord(id, "w", 1, 2, 3, who, action, target, amount, detail, extra, null, PayloadRule.NONE, 0),
                hasPayload, dropped);
    }

    private static StoredRecord rec(long id, Actor who, Action action, String target, int amount, String detail) {
        return rec(id, who, action, target, amount, detail, "", false, false);
    }

    private static RollbackPlan plan(Function<StoredRecord, Optional<String>> placer, Set<Position> later, StoredRecord... rs) {
        return RollbackPlanner.plan(List.of(rs), placer, later);
    }

    @Test
    void breaksBecomeSetBlockWithRecordedState() {
        RollbackPlan p = plan(NOBODY, Set.of(), rec(5, STEVE, Action.BREAK, "minecraft:chest", 1, "minecraft:chest[facing=north]", "", true, false));
        assertEquals(List.of(new SetBlock(P, "minecraft:chest[facing=north]", 5, 5)), p.steps());
        assertEquals(1, p.counts().blocksRestored());
        assertEquals(0, p.counts().blocksRemoved());
    }

    @Test
    void placeRestoresReplacedOrAir() {
        RollbackPlan p = plan(NOBODY, Set.of(),
                rec(2, STEVE, Action.PLACE, "minecraft:stone", 1, "minecraft:stone", "minecraft:dirt", false, false),
                rec(1, STEVE, Action.PLACE, "minecraft:stone", 1, "minecraft:stone", "", false, false));
        assertEquals(List.of(new SetBlock(P, "minecraft:dirt", 0, 2), new SetBlock(P, "minecraft:air", 0, 1)), p.steps());
        assertEquals(2, p.counts().blocksRemoved());
    }

    @Test
    void newestFirstSoSpotEndsAtEarliestState() {
        RollbackPlan p = plan(NOBODY, Set.of(),
                rec(3, STEVE, Action.BREAK, "minecraft:stone", 1, "minecraft:stone"),
                rec(2, STEVE, Action.PLACE, "minecraft:stone", 1, "minecraft:stone", "minecraft:dirt", false, false),
                rec(1, STEVE, Action.BREAK, "minecraft:dirt", 1, "minecraft:dirt"));
        assertEquals(List.of(3L, 2L, 1L), p.steps().stream().map(RollbackStep::recordId).toList());
        assertEquals("minecraft:dirt", ((SetBlock) p.steps().get(2)).state());
    }

    @Test
    void ownChestTakeSkipped() {
        StoredRecord take = rec(1, STEVE, Action.CONTAINER_TAKE, "minecraft:diamond", 3, "minecraft:chest");
        RollbackPlan p = plan(r -> Optional.of("steve-key"), Set.of(), take);
        assertTrue(p.steps().isEmpty());
        assertEquals(1, p.counts().ownSkipped());
        RollbackPlan q = plan(r -> Optional.of("alex-key"), Set.of(), take);
        assertEquals(List.of(new AddItems(P, "minecraft:diamond", 3, 0, 1)), q.steps());
        assertEquals(3, q.counts().itemsBack());
        assertEquals(1, q.counts().containers());
    }

    @Test
    void ownBlockBreakSkipped() {
        RollbackPlan p = plan(r -> Optional.of("steve-key"), Set.of(), rec(1, STEVE, Action.BREAK, "minecraft:stone", 1, "minecraft:stone"));
        assertTrue(p.steps().isEmpty());
        assertEquals(1, p.counts().ownSkipped());
    }

    @Test
    void creeperBlastOfTargetsOwnChestStillRestored() {
        Actor blast = Actor.creeperTargeting(java.util.UUID.fromString("11111111-2222-3333-4444-555555555555"), "Steve");
        Function<StoredRecord, Optional<String>> placer = r -> Optional.of(blast.key());
        RollbackPlan p = plan(placer, Set.of(), rec(1, blast, Action.EXPLOSION, "minecraft:chest", 1, "minecraft:chest", "", true, false));
        assertEquals(1, p.steps().size());
        assertEquals(0, p.counts().ownSkipped());
        assertEquals(1, p.counts().blocksRestored());
    }

    @Test
    void placesAndPutsAlwaysUndone() {
        Function<StoredRecord, Optional<String>> self = r -> Optional.of("steve-key");
        RollbackPlan p = plan(self, Set.of(),
                rec(2, STEVE, Action.CONTAINER_PUT, "minecraft:dirt", 4, "minecraft:chest"),
                rec(1, STEVE, Action.PLACE, "minecraft:chest", 1, "minecraft:chest", "", false, false));
        assertEquals(2, p.steps().size());
        assertEquals(0, p.counts().ownSkipped());
        assertEquals(new RemoveItems(P, "minecraft:dirt", 4, 0, 2), p.steps().get(0));
        assertEquals(new SetBlock(P, "minecraft:air", 0, 1), p.steps().get(1));
        assertEquals(1, p.counts().containers());
    }

    @Test
    void enderRecordsSkipped() {
        RollbackPlan p = plan(NOBODY, Set.of(),
                rec(2, STEVE, Action.CONTAINER_TAKE, "minecraft:diamond", 1, "ender"),
                rec(1, STEVE, Action.CONTAINER_PUT, "minecraft:diamond", 1, "ender"));
        assertTrue(p.steps().isEmpty());
        assertEquals(2, p.counts().enderSkipped());
    }

    @Test
    void killsAndCommandsIgnored() {
        RollbackPlan p = plan(NOBODY, Set.of(),
                rec(5, STEVE, Action.KILL, "minecraft:cow", 1, ""),
                rec(4, STEVE, Action.DEATH, "minecraft:player", 1, ""),
                rec(3, STEVE, Action.COMMAND, "say", 1, "say hi"),
                rec(2, STEVE, Action.ROLLBACK, "x", 1, ""),
                rec(1, STEVE, Action.UNDO, "x", 1, ""));
        assertTrue(p.steps().isEmpty());
        assertEquals(new RollbackPlan.Counts(0, 0, 0, 0, 0, 0, 0, 0), p.counts());
    }

    @Test
    void putWithoutDetailsRemovesPlainOnly() {
        RollbackPlan p = plan(NOBODY, Set.of(),
                rec(2, STEVE, Action.CONTAINER_PUT, "minecraft:sword", 1, "minecraft:chest", "", true, false),
                rec(1, STEVE, Action.CONTAINER_PUT, "minecraft:dirt", 2, "minecraft:chest"));
        assertEquals(2L, ((RemoveItems) p.steps().get(0)).payloadLogId());
        assertEquals(0L, ((RemoveItems) p.steps().get(1)).payloadLogId());
    }

    @Test
    void changedLaterCountedAndSkippable() {
        Position other = new Position("w", 9, 9, 9);
        StoredRecord atOther = new StoredRecord(1,
                new BlockLogRecord(1, "w", 9, 9, 9, STEVE, Action.BREAK, "minecraft:stone", 1, "minecraft:stone"), false, false);
        StoredRecord dropped = rec(2, STEVE, Action.BREAK, "minecraft:chest", 1, "minecraft:chest", "", false, true);
        RollbackPlan p = plan(NOBODY, Set.of(other), dropped, atOther);
        assertEquals(1, p.counts().changedLater());
        assertEquals(1, p.counts().withoutContents());
        assertEquals(2, p.steps().size());
        RollbackPlan q = p.withoutChanged(Set.of(other));
        assertEquals(1, q.steps().size());
        assertEquals(P, q.steps().get(0).pos());
        assertEquals(0, q.counts().changedLater());
        assertEquals(1, q.counts().blocksRestored());
        assertEquals(1, q.counts().withoutContents());
        RollbackPlan r = p.withoutChanged(Set.of(P));
        assertEquals(0, r.counts().withoutContents());
    }

    @Test
    void rolledBackTwiceAddsNothing() {
        // The store's candidates query already leaves out rolled-back records; the planner also guards.
        StoredRecord done = new StoredRecord(1,
                new BlockLogRecord(1, "w", 1, 2, 3, STEVE, Action.CONTAINER_TAKE, "minecraft:diamond", 3, "minecraft:chest",
                        "", null, PayloadRule.NONE, 7),
                false, false);
        RollbackPlan p = plan(NOBODY, Set.of(), done);
        assertTrue(p.steps().isEmpty());
        assertEquals(0, p.counts().itemsBack());
    }

    private static StoredRecord at(long id, int x, Action action, String target, String detail) {
        return new StoredRecord(id, new BlockLogRecord(id, "w", x, 2, 3, STEVE, action, target, 1, detail), false,
                false);
    }

    @Test
    void leftBehindIsWhatTheNewestRecordAtEachSpotLeft() {
        java.util.Map<Position, String> left = RollbackPlanner.leftBehind(List.of(
                at(9, 1, Action.BREAK, "minecraft:stone", "minecraft:stone"),           // newest at x=1
                at(8, 1, Action.PLACE, "minecraft:stone", "minecraft:stone"),
                at(7, 2, Action.PLACE, "minecraft:oak_log", "minecraft:oak_log[axis=y]"),
                at(6, 3, Action.EXPLOSION, "minecraft:dirt", "minecraft:dirt"),
                at(5, 4, Action.CONTAINER_TAKE, "minecraft:diamond", "minecraft:chest"))); // blocks only
        assertEquals(java.util.Map.of(
                new Position("w", 1, 2, 3), "minecraft:air",
                new Position("w", 2, 2, 3), "minecraft:oak_log",
                new Position("w", 3, 2, 3), "minecraft:air"), left);
    }

    @Test
    void differingSpotsAreThoseLoadedAndNotAsExpected() {
        Position a = new Position("w", 1, 2, 3);
        Position b = new Position("w", 2, 2, 3);
        Position c = new Position("w", 3, 2, 3);
        Position d = new Position("w", 4, 2, 3);
        java.util.Map<Position, String> now = new java.util.HashMap<>();
        now.put(a, "minecraft:water");   // flowed in
        now.put(b, "minecraft:oak_log");
        now.put(d, "minecraft:void_air");
        // c is in a chunk that is not loaded
        assertEquals(Set.of(a), RollbackPlanner.differing(java.util.Map.of(a, "minecraft:air", b,
                "minecraft:oak_log", c, "minecraft:air", d, "minecraft:air"), now::get));
    }

    @Test
    void blockIdDropsTheStatePartAndTreatsEveryAirAlike() {
        assertEquals("minecraft:oak_log", RollbackPlanner.blockId("minecraft:oak_log[axis=y]"));
        assertEquals("minecraft:stone", RollbackPlanner.blockId("minecraft:stone"));
        assertEquals("minecraft:air", RollbackPlanner.blockId("minecraft:cave_air"));
        assertEquals("minecraft:air", RollbackPlanner.blockId(""));
    }

    @Test
    void withChangedRecountsChangedLater() {
        Position other = new Position("w", 9, 9, 9);
        StoredRecord atOther = new StoredRecord(1,
                new BlockLogRecord(1, "w", 9, 9, 9, STEVE, Action.BREAK, "minecraft:stone", 1, "minecraft:stone"), false, false);
        RollbackPlan p = plan(NOBODY, Set.of(), rec(2, STEVE, Action.BREAK, "minecraft:stone", 1, "minecraft:stone"), atOther);
        assertEquals(0, p.counts().changedLater());
        RollbackPlan q = p.withChanged(Set.of(other, P));
        assertEquals(2, q.counts().changedLater());
        assertEquals(p.steps(), q.steps());
        assertEquals(p.counts().blocksRestored(), q.counts().blocksRestored());
    }

    // ---- a put and a take of the same item by the same player at the same spot cancel out ----

    private static StoredRecord item(long id, Actor who, Action action, String item, int amount, int x,
            boolean hasDetails) {
        return new StoredRecord(id, new BlockLogRecord(id, "w", x, 2, 3, who, action, item, amount, "minecraft:chest",
                "", null, PayloadRule.NONE, 0), hasDetails, false);
    }

    private static RollbackPlan netted(Function<StoredRecord, Optional<String>> placer, Map<Long, byte[]> details,
            StoredRecord... newestFirst) {
        return RollbackPlanner.plan(List.of(newestFirst), placer, Set.of(), s -> {
            assertTrue(s.hasPayload(), "details are only looked up for records that kept them");
            return Optional.ofNullable(details.get(s.id()));
        });
    }

    @Test
    void putThenTakeBackWithDetailsKnownForOnlyOneCreatesNothing() {
        // the put kept the sword's enchantments, the take did not: rolling both back would add a plain sword
        // and fail to find the enchanted one, so they cancel out instead
        RollbackPlan p = netted(NOBODY, Map.of(1L, new byte[] {1}),
                item(2, STEVE, Action.CONTAINER_TAKE, "minecraft:diamond_sword", 1, 1, false),
                item(1, STEVE, Action.CONTAINER_PUT, "minecraft:diamond_sword", 1, 1, true));
        assertEquals(List.of(), p.steps());
        assertEquals(0, p.counts().itemsBack());
    }

    @Test
    void takeThenPartlyPutBackLeavesTheRest() {
        RollbackPlan p = netted(NOBODY, Map.of(),
                item(2, STEVE, Action.CONTAINER_PUT, "minecraft:diamond", 2, 1, false),
                item(1, STEVE, Action.CONTAINER_TAKE, "minecraft:diamond", 5, 1, false));
        assertEquals(List.of(new AddItems(new Position("w", 1, 2, 3), "minecraft:diamond", 3, 0, 1)), p.steps());
        assertEquals(3, p.counts().itemsBack());
    }

    @Test
    void putThenTakeOfMoreLeavesTheExtraTake() {
        RollbackPlan p = netted(NOBODY, Map.of(),
                item(3, STEVE, Action.CONTAINER_TAKE, "minecraft:diamond", 4, 1, false),
                item(2, STEVE, Action.CONTAINER_PUT, "minecraft:diamond", 1, 1, false),
                item(1, STEVE, Action.CONTAINER_PUT, "minecraft:diamond", 2, 1, false));
        assertEquals(List.of(new AddItems(new Position("w", 1, 2, 3), "minecraft:diamond", 1, 0, 3)), p.steps());
    }

    @Test
    void differentPlayerSpotOrItemIsNotNetted() {
        RollbackPlan p = netted(NOBODY, Map.of(),
                item(6, ALEX, Action.CONTAINER_TAKE, "minecraft:diamond", 1, 1, false),
                item(5, STEVE, Action.CONTAINER_PUT, "minecraft:diamond", 1, 1, false),
                item(4, STEVE, Action.CONTAINER_TAKE, "minecraft:diamond", 1, 2, false),
                item(3, STEVE, Action.CONTAINER_PUT, "minecraft:diamond", 1, 3, false),
                item(2, STEVE, Action.CONTAINER_TAKE, "minecraft:emerald", 1, 3, false));
        assertEquals(List.of(6L, 5L, 4L, 3L, 2L), p.steps().stream().map(RollbackStep::recordId).toList());
    }

    @Test
    void differentKnownDetailsAreDifferentItems() {
        // put an enchanted sword, took a different (also known) one: give back the taken one, take out the put one
        RollbackPlan p = netted(NOBODY, Map.of(1L, new byte[] {1}, 2L, new byte[] {2}),
                item(2, STEVE, Action.CONTAINER_TAKE, "minecraft:diamond_sword", 1, 1, true),
                item(1, STEVE, Action.CONTAINER_PUT, "minecraft:diamond_sword", 1, 1, true));
        assertEquals(List.of(2L, 1L), p.steps().stream().map(RollbackStep::recordId).toList());

        RollbackPlan same = netted(NOBODY, Map.of(1L, new byte[] {1}, 2L, new byte[] {1}),
                item(2, STEVE, Action.CONTAINER_TAKE, "minecraft:diamond_sword", 1, 1, true),
                item(1, STEVE, Action.CONTAINER_PUT, "minecraft:diamond_sword", 1, 1, true));
        assertEquals(List.of(), same.steps());
    }

    @Test
    void ownContainerPutAndTakeBackCancelBeforeTheOwnCheck() {
        Function<StoredRecord, Optional<String>> self = r -> Optional.of("steve-key");
        RollbackPlan p = netted(self, Map.of(),
                item(2, STEVE, Action.CONTAINER_TAKE, "minecraft:dirt", 3, 1, false),
                item(1, STEVE, Action.CONTAINER_PUT, "minecraft:dirt", 3, 1, false));
        assertEquals(List.of(), p.steps());
        assertEquals(0, p.counts().ownSkipped());
    }

    @Test
    void enderRecordsAreNotNetted() {
        RollbackPlan p = netted(NOBODY, Map.of(),
                rec(2, STEVE, Action.CONTAINER_TAKE, "minecraft:diamond", 1, "ender"),
                rec(1, STEVE, Action.CONTAINER_PUT, "minecraft:diamond", 1, "ender"));
        assertEquals(2, p.counts().enderSkipped());
    }
}
