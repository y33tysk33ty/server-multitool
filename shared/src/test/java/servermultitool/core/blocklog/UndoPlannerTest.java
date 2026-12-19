package servermultitool.core.blocklog;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import org.junit.jupiter.api.Test;
import servermultitool.core.blocklog.RollbackStep.SetBlock;

class UndoPlannerTest {
    private static final Actor STEVE = new Actor("steve-key", "Steve");
    private static final Position P1 = new Position("w", 1, 64, 0);
    private static final Position P2 = new Position("w", 2, 64, 0);
    private static final Position P3 = new Position("w", 3, 64, 0);
    private static final Position P4 = new Position("w", 4, 64, 0);
    private static final Position P5 = new Position("w", 5, 64, 0);
    private static final Function<Position, String> UNLOADED = p -> null;

    private static BlockLogRecord rec(Position p, Action a, String target, String detail, String extra) {
        return new BlockLogRecord(1, p.world(), p.x(), p.y(), p.z(), STEVE, a, target, 1, detail, extra, null,
                PayloadRule.NONE, 7);
    }

    @Test
    void undoRestoresSnapshotsNewestFirst() {
        byte[] chestData = {1, 2, 3};
        List<Snapshot> newestFirst = List.of(
                new Snapshot(P1, "minecraft:chest[facing=north]", chestData), // taken by a later step at P1
                new Snapshot(P2, "minecraft:air", null),
                new Snapshot(P1, "minecraft:stone", null),                    // the earliest at P1: what was there
                new Snapshot(P3, "minecraft:barrel[facing=up]", new byte[] {9}));
        UndoPlanner.UndoPlan plan = UndoPlanner.plan(newestFirst, Map.of(), UNLOADED, Set.of());
        List<RollbackStep> steps = plan.steps();
        assertEquals(3, steps.size());
        assertEquals(new SetBlock(P2, "minecraft:air", 0, 0), steps.get(0));
        assertEquals(new SetBlock(P1, "minecraft:stone", 0, 0), steps.get(1));
        SetBlock barrel = (SetBlock) steps.get(2);
        assertEquals(P3, barrel.pos());
        assertEquals("minecraft:barrel[facing=up]", barrel.state());
        assertTrue(barrel.payloadLogId() != 0);
        assertArrayEquals(new byte[] {9}, plan.payloads().get(barrel.payloadLogId()));
        assertEquals(1, plan.payloads().size());
        assertEquals(0, plan.changed().size());
    }

    @Test
    void undoCountsChangedAfter() {
        List<Snapshot> snaps = List.of(
                new Snapshot(P1, "minecraft:air", null),
                new Snapshot(P2, "minecraft:stone", null),
                new Snapshot(P3, "minecraft:barrel[facing=up]", new byte[] {1}),
                new Snapshot(P4, "minecraft:air", null),
                new Snapshot(P5, "minecraft:dirt", null));
        Map<Position, String> left = Map.of(
                P1, "minecraft:chest",  // the rollback put a chest back here
                P2, "minecraft:air",    // and removed a placed block here
                P4, "minecraft:oak_log",
                P5, "minecraft:air");
        Map<Position, String> now = new HashMap<>();
        now.put(P1, "minecraft:chest");     // as the rollback left it
        now.put(P2, "minecraft:water");     // water flowed in since: changed
        now.put(P3, "minecraft:barrel");    // same block, but someone used it since (a newer record)
        now.put(P5, "minecraft:cave_air");  // air is air
        // P4's chunk is not loaded: checked when the undo reaches it
        UndoPlanner.UndoPlan plan = UndoPlanner.plan(snaps, left, now::get, Set.of(P3));
        assertEquals(Set.of(P2, P3), plan.changed());
        assertEquals(Map.of(P4, "minecraft:oak_log"), plan.checkAtApply());

        UndoPlanner.UndoPlan skip = plan.withoutChanged();
        assertEquals(List.of(P1, P4, P5), skip.steps().stream().map(RollbackStep::pos).toList());
        assertEquals(Set.of(), skip.changed());
        assertEquals(Map.of(P4, "minecraft:oak_log"), skip.checkAtApply());
        assertTrue(skip.payloads().isEmpty()); // the barrel's data went with its step

        UndoPlanner.UndoPlan all = plan.restoreAll();
        assertEquals(5, all.steps().size());
        assertEquals(Map.of(), all.checkAtApply());
        assertEquals(1, all.payloads().size());
    }

    @Test
    void containerOnlySpotsExpectTheBlockTheSnapshotHad() {
        List<Snapshot> snaps = List.of(new Snapshot(P3, "minecraft:barrel[facing=up]", new byte[] {1}));
        assertEquals(Set.of(), UndoPlanner.plan(snaps, Map.of(), p -> "minecraft:barrel", Set.of()).changed());
        assertEquals(Set.of(P3), UndoPlanner.plan(snaps, Map.of(), p -> "minecraft:air", Set.of()).changed());
    }

    @Test
    void leftByRollbackIsTheOldestRecordsStateAtEachSpot() {
        String door = "minecraft:oak_door[facing=north,half=lower,hinge=left,open=false,powered=false]";
        List<BlockLogRecord> newestFirst = List.of(
                rec(P1, Action.BREAK, "minecraft:stone", "minecraft:stone", ""),
                rec(P1, Action.PLACE, "minecraft:dirt", "minecraft:dirt", "minecraft:grass_block[snowy=false]"),
                rec(P2, Action.PLACE, "minecraft:stone", "minecraft:stone", ""),
                rec(P3, Action.CONTAINER_TAKE, "minecraft:diamond", "minecraft:barrel", ""),
                rec(P4, Action.EXPLOSION, "minecraft:tnt", "minecraft:tnt", ""),
                rec(P5, Action.BREAK, "minecraft:oak_door", door, ""));
        Map<Position, String> left = UndoPlanner.leftByRollback(newestFirst);
        assertEquals(Map.of(
                P1, "minecraft:grass_block",
                P2, "minecraft:air",
                P4, "minecraft:tnt",
                P5, "minecraft:oak_door",
                new Position("w", 5, 65, 0), "minecraft:oak_door"), left);
    }

    @Test
    void spotAlreadyPutBackByAnEarlierUndoIsNotChanged() {
        // a first undo stopped after putting P1 back; running undo again must not call it changed
        List<Snapshot> snaps = List.of(
                new Snapshot(P1, "minecraft:stone", null),
                new Snapshot(P2, "minecraft:dirt", null));
        Map<Position, String> left = Map.of(P1, "minecraft:air", P2, "minecraft:air");
        Map<Position, String> now = new HashMap<>();
        now.put(P1, "minecraft:stone"); // already back as it was before the rollback
        // P2 is not loaded
        UndoPlanner.UndoPlan plan = UndoPlanner.plan(snaps, left, now::get, Set.of()); // nobody else was there
        assertEquals(Set.of(), plan.changed());
        assertEquals(Map.of(P2, "minecraft:air"), plan.checkAtApply());
        assertEquals(2, plan.steps().size());
    }

    @Test
    void sameBlockAsBeforeButSomeoneChangedItSinceIsChanged() {
        // the rollback removed the griefer's chest; another player then placed and filled their own chest there
        List<Snapshot> snaps = List.of(new Snapshot(P1, "minecraft:chest[facing=north]", new byte[] {1}));
        Map<Position, String> left = Map.of(P1, "minecraft:air");
        UndoPlanner.UndoPlan plan = UndoPlanner.plan(snaps, left, p -> "minecraft:chest", Set.of(P1));
        assertEquals(Set.of(P1), plan.changed());
        assertEquals(List.of(), plan.withoutChanged().steps());
    }

    @Test
    void dataIsLeftOutOfTheWaitingPlanAndFetchedAgain() {
        List<Snapshot> snaps = List.of(
                new Snapshot(P1, "minecraft:chest", new byte[] {1}),
                new Snapshot(P2, "minecraft:air", null),
                new Snapshot(P3, "minecraft:barrel", new byte[] {3}));
        UndoPlanner.UndoPlan plan = UndoPlanner.plan(snaps, Map.of(), p -> "minecraft:stone", Set.of());
        UndoPlanner.UndoPlan light = plan.withoutData();
        assertTrue(light.payloads().isEmpty());
        assertEquals(plan.steps(), light.steps());
        assertEquals(plan.changed(), light.changed());
        UndoPlanner.UndoPlan skip = light.withoutChanged(); // still works without the data
        assertEquals(List.of(), skip.steps());
        Map<Long, byte[]> again = UndoPlanner.dataFor(snaps, light.restoreAll().steps());
        assertEquals(plan.payloads().keySet(), again.keySet());
        for (Map.Entry<Long, byte[]> e : again.entrySet()) {
            assertArrayEquals(plan.payloads().get(e.getKey()), e.getValue());
        }
    }

    @Test
    void contentsChangedAfterTheRollbackCountAsChanged() {
        // the rollback put items back into chests at P1..P4; P5 it only turned to stone
        List<Snapshot> snaps = List.of(
                new Snapshot(P1, "minecraft:chest", new byte[] {1}),
                new Snapshot(P2, "minecraft:chest", new byte[] {2}),
                new Snapshot(P3, "minecraft:chest", new byte[] {3}),
                new Snapshot(P4, "minecraft:chest", new byte[] {4}),
                new Snapshot(P5, "minecraft:stone", null));
        Map<Position, ContentsHash.Check> contents = Map.of(
                P1, new ContentsHash.Check(P1, "before1", "left1"),
                P2, new ContentsHash.Check(P2, "before2", "left2"),
                P3, new ContentsHash.Check(P3, "before3", "left3"),
                P4, new ContentsHash.Check(P4, "before4", "left4"));
        Map<Position, String> nowContents = new HashMap<>();
        nowContents.put(P1, "left1");   // as the rollback left it
        nowContents.put(P2, "drained"); // a hopper emptied it since
        nowContents.put(P3, "before3"); // an earlier undo that stopped already put it back
        // P4's chunk is not loaded: checked when the undo reaches it
        UndoPlanner.UndoPlan plan = UndoPlanner.plan(snaps, Map.of(), p -> p.equals(P4) ? null
                : p.equals(P5) ? "minecraft:stone" : "minecraft:chest", Set.of(), contents, nowContents::get);
        assertEquals(Set.of(P2), plan.changed());
        assertEquals(Map.of(P4, "minecraft:chest"), plan.checkAtApply());
        assertEquals(contents, plan.contents());

        UndoPlanner.UndoPlan skip = plan.withoutChanged();
        assertEquals(List.of(P1, P3, P4, P5), skip.steps().stream().map(RollbackStep::pos).toList());
        // with "skip changed spots" every remaining spot with contents is checked again when the undo gets there
        assertEquals(Map.of(P1, contents.get(P1), P3, contents.get(P3), P4, contents.get(P4)), skip.contents());
        assertEquals(skip.contents(), skip.withoutData().contents());

        UndoPlanner.UndoPlan all = plan.restoreAll();
        assertEquals(5, all.steps().size());
        assertEquals(Map.of(), all.contents(), "restore all checks nothing on the way");
    }

    @Test
    void aBlockChangeOrNewerRecordStillWinsOverMatchingContents() {
        List<Snapshot> snaps = List.of(new Snapshot(P1, "minecraft:chest", new byte[] {1}),
                new Snapshot(P2, "minecraft:chest", new byte[] {2}));
        Map<Position, ContentsHash.Check> contents = Map.of(
                P1, new ContentsHash.Check(P1, "b1", "l1"), P2, new ContentsHash.Check(P2, "b2", "l2"));
        UndoPlanner.UndoPlan plan = UndoPlanner.plan(snaps, Map.of(), p -> p.equals(P1) ? "minecraft:barrel"
                : "minecraft:chest", Set.of(P2), contents, p -> p.equals(P1) ? "l1" : "l2");
        assertEquals(Set.of(P1, P2), plan.changed());
    }

    @Test
    void afterACrashOnlySpotsWithNewerRecordsCountAsChanged() {
        Position reverted = new Position("w", 1, 0, 0);
        Position touched = new Position("w", 2, 0, 0);
        Position unloaded = new Position("w", 3, 0, 0);
        List<Snapshot> snaps = List.of(new Snapshot(reverted, "minecraft:chest", new byte[] {1}),
                new Snapshot(touched, "minecraft:air", null), new Snapshot(unloaded, "minecraft:air", null));
        Set<Position> records = Set.of(touched);
        // the chest holds something between "before" and "left": the crash kept only some of its changes
        UndoPlanner.UndoPlan plan = UndoPlanner.plan(snaps, Map.of(),
                p -> p.equals(unloaded) ? null : p.equals(reverted) ? "minecraft:chest" : "minecraft:stone", records,
                Map.of(reverted, new ContentsHash.Check(reverted, "before", "left")), p -> "between");
        assertEquals(Set.of(reverted, touched), plan.changed());

        UndoPlanner.UndoPlan cutOff = plan.afterCrash(records);
        assertEquals(Set.of(touched), cutOff.changed());
        assertEquals(plan.steps(), cutOff.steps());
        UndoPlanner.UndoPlan skip = cutOff.withoutChanged();
        assertEquals(2, skip.steps().size());
        assertEquals(Map.of(), skip.checkAtApply(), "not checked on the way either");
        assertEquals(Map.of(), skip.contents());
    }
}
