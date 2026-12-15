package servermultitool.core.blocklog;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.OptionalInt;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import servermultitool.core.blocklog.RollbackProgress.StepResult;
import servermultitool.core.blocklog.RollbackProgress.Unsaved;
import servermultitool.core.blocklog.RollbackStep.AddItems;
import servermultitool.core.blocklog.RollbackStep.RemoveItems;
import servermultitool.core.blocklog.RollbackStep.SetBlock;

class RollbackProgressTest {
    private static final long MS = TimeUnit.MILLISECONDS.toNanos(1);

    /** A clock the test moves by hand, in nanoseconds. */
    private static final class FakeNanos {
        long now;

        long get() {
            return now;
        }
    }

    private static List<RollbackStep> blocks(int n) {
        List<RollbackStep> steps = new ArrayList<>();
        for (int i = 1; i <= n; i++) {
            steps.add(new SetBlock(new Position("w", i, 64, 0), "minecraft:stone", 0, i));
        }
        return steps;
    }

    private static Snapshot snap(RollbackStep s) {
        return new Snapshot(s.pos(), "minecraft:air", null);
    }

    @Test
    void budgetStopsBatchWhenTimeUsed() {
        FakeNanos clock = new FakeNanos();
        RollbackProgress p = new RollbackProgress(blocks(10), clock::get);
        List<RollbackStep> seen = new ArrayList<>();

        // each step takes 1 ms; a 2 ms budget fits two steps per tick
        p.runTick(2, s -> {
            seen.add(s);
            clock.now += MS;
            return StepResult.applied(snap(s));
        });
        assertEquals(2, seen.size());
        assertEquals(2, p.index());
        assertFalse(p.done());

        p.runTick(2, s -> {
            seen.add(s);
            clock.now += MS;
            return StepResult.applied(snap(s));
        });
        assertEquals(4, seen.size());
        assertEquals(3L, seen.get(2).recordId(), "the next tick carries on where the last stopped");
    }

    @Test
    void slowStepStillMakesProgressEachTick() {
        FakeNanos clock = new FakeNanos();
        RollbackProgress p = new RollbackProgress(blocks(3), clock::get);
        int[] calls = {0};
        p.runTick(2, s -> {
            calls[0]++;
            clock.now += 50 * MS;
            return StepResult.applied(snap(s));
        });
        assertEquals(1, calls[0]);
    }

    @Test
    void stopMidwayReportsOnlyAppliedIds() {
        FakeNanos clock = new FakeNanos();
        RollbackProgress p = new RollbackProgress(blocks(6), clock::get);
        // step 2 fails without changing anything, so it is not applied
        p.runTick(1000, s -> {
            if (s.recordId() == 4) {
                p.stop();
            }
            return s.recordId() == 2 ? StepResult.failed() : StepResult.applied(snap(s));
        });

        assertTrue(p.done());
        assertTrue(p.stopped());
        Unsaved u = p.takeUnsaved();
        assertEquals(List.of(1L, 3L, 4L), u.recordIds());
        assertEquals(3, u.snapshots().size());
        assertEquals(1, p.counts().failed());
        assertEquals(3, p.counts().applied());

        // nothing more runs after a stop
        p.runTick(1000, s -> {
            throw new AssertionError("ran after stop: " + s);
        });
        assertTrue(p.takeUnsaved().recordIds().isEmpty());
    }

    @Test
    void snapshotsMatchAppliedSteps() {
        FakeNanos clock = new FakeNanos();
        Position chest = new Position("w", 5, 5, 5);
        Position door = new Position("w", 1, 1, 1);
        Position doorTop = new Position("w", 1, 2, 1);
        List<RollbackStep> steps = List.of(
                new SetBlock(door, "minecraft:oak_door[half=lower]", 7, 10),
                new AddItems(chest, "minecraft:diamond", 3, 0, 11),
                new RemoveItems(chest, "minecraft:dirt", 64, 0, 12),
                new SetBlock(new Position("w", 2, 2, 2), "minecraft:stone", 0, 13),
                new SetBlock(new Position("w", 3, 3, 3), "minecraft:stone", 0, 14));
        RollbackProgress p = new RollbackProgress(steps, clock::get);
        p.runTick(1000, s -> switch ((int) s.recordId()) {
            // the door step also puts back its top half
            case 10 -> StepResult.applied(new Snapshot(door, "minecraft:air", null),
                    new Snapshot(doorTop, "minecraft:air", null)).withContentsFailed();
            case 11 -> StepResult.applied(new Snapshot(chest, "minecraft:chest", new byte[] {1})).withItemsDropped(2);
            case 12 -> StepResult.noContainer();
            case 13 -> StepResult.applied(); // already as recorded: nothing changed, still covered
            default -> StepResult.applied(new Snapshot(s.pos(), "minecraft:dirt", null));
        });

        assertTrue(p.done());
        assertFalse(p.stopped());
        Unsaved u = p.takeUnsaved();
        assertEquals(List.of(10L, 11L, 13L, 14L), u.recordIds());
        assertEquals(List.of(door, doorTop, chest, new Position("w", 3, 3, 3)),
                u.snapshots().stream().map(Snapshot::pos).toList());
        assertEquals("minecraft:chest", u.snapshots().get(2).state());

        RollbackProgress.Counts c = p.counts();
        assertEquals(4, c.applied());
        assertEquals(1, c.contentsFailed());
        assertEquals(2, c.itemsDropped());
        assertEquals(1, c.noContainer());
        assertEquals(0, c.failed());
        assertEquals(5, c.total());
    }

    @Test
    void keepsOnlyFirstSnapshotPerSpot() {
        FakeNanos clock = new FakeNanos();
        Position chest = new Position("w", 5, 5, 5);
        List<RollbackStep> steps = List.of(
                new SetBlock(chest, "minecraft:chest", 0, 1),
                new AddItems(chest, "minecraft:diamond", 3, 0, 2),
                new AddItems(chest, "minecraft:gold_ingot", 3, 0, 3));
        RollbackProgress p = new RollbackProgress(steps, clock::get);
        assertFalse(p.hasSnapshot(chest));
        p.runTick(1000, s -> {
            if (s.recordId() == 1) {
                return StepResult.applied(new Snapshot(chest, "minecraft:air", null));
            }
            // a runner skips taking it once one is kept; a later one given anyway is not saved
            assertTrue(p.hasSnapshot(chest));
            return StepResult.applied(new Snapshot(chest, "minecraft:chest", new byte[] {9}));
        });
        Unsaved u = p.takeUnsaved();
        assertEquals(List.of(1L, 2L, 3L), u.recordIds());
        assertEquals(1, u.snapshots().size());
        assertEquals("minecraft:air", u.snapshots().get(0).state(), "undo goes back to the earliest state");
    }

    @Test
    void savesEveryFiveSecondsOrManySteps() {
        FakeNanos clock = new FakeNanos();
        RollbackProgress p = new RollbackProgress(blocks(3000), clock::get);
        assertFalse(p.saveDue(), "nothing to save yet");
        p.runTick(1000, s -> s.recordId() <= 10 ? StepResult.applied(snap(s)) : stopAt(p, s));
        assertFalse(p.saveDue(), "a few steps within 5 seconds wait");
        clock.now = 5_000 * MS;
        assertTrue(p.saveDue());
        Unsaved first = p.takeUnsaved();
        assertEquals(10, first.recordIds().size());
        assertFalse(p.saveDue(), "taken; the 5 seconds start again");
        assertTrue(p.takeUnsaved().recordIds().isEmpty());

        // many steps are saved without waiting
        RollbackProgress q = new RollbackProgress(blocks(3000), clock::get);
        q.runTick(1000, s -> s.recordId() <= RollbackProgress.SAVE_EVERY_STEPS ? StepResult.applied(snap(s))
                : stopAt(q, s));
        assertTrue(q.saveDue());
    }

    private static StepResult stopAt(RollbackProgress p, RollbackStep s) {
        p.stop();
        return StepResult.failed();
    }

    @Test
    void itemsMissingAreCounted() {
        FakeNanos clock = new FakeNanos();
        RollbackProgress p = new RollbackProgress(
                List.of(new RemoveItems(new Position("w", 0, 0, 0), "minecraft:dirt", 10, 0, 1)), clock::get);
        p.runTick(1000, s -> StepResult.applied(snap(s)).withItemsMissing(4));
        assertEquals(4, p.counts().itemsMissing());
    }

    @Test
    void emptyPlanIsDoneAtOnce() {
        RollbackProgress p = new RollbackProgress(List.of(), () -> 0);
        assertTrue(p.done());
        assertEquals(100, p.percent());
    }

    @Test
    void progressLineEveryFiveSecondsOnlyForLongRollbacks() {
        FakeNanos clock = new FakeNanos();
        RollbackProgress p = new RollbackProgress(blocks(100), clock::get);
        // 42 steps fit in the first tick: the 43rd sees the budget spent
        p.runTick(42, s -> {
            clock.now += MS;
            return StepResult.applied(snap(s));
        });
        assertEquals(42, p.percent());

        clock.now = 4_900 * MS;
        assertEquals(OptionalInt.empty(), p.progressLineDue(), "no line in the first 5 seconds");
        clock.now = 5_000 * MS;
        assertEquals(OptionalInt.of(42), p.progressLineDue());
        clock.now = 7_000 * MS;
        assertEquals(OptionalInt.empty(), p.progressLineDue(), "at most one line per 5 seconds");
        clock.now = 10_000 * MS;
        assertEquals(OptionalInt.of(42), p.progressLineDue());

        p.stop();
        clock.now = 20_000 * MS;
        assertEquals(OptionalInt.empty(), p.progressLineDue(), "no progress line once done");
        assertEquals(20_000, p.elapsedMillis());
    }

    @Test
    void spotsChangedSinceAreCountedNotMarked() {
        FakeNanos clock = new FakeNanos();
        List<RollbackStep> steps = blocks(3);
        RollbackProgress p = new RollbackProgress(steps, clock::get);
        p.runTick(100, s -> s.recordId() == 2 ? StepResult.changedSince() : StepResult.applied(snap(s)));
        assertTrue(p.done());
        assertEquals(new RollbackProgress.Counts(3, 2, 0, 0, 0, 0, 0, 1), p.counts());
        assertEquals(List.of(1L, 3L), p.takeUnsaved().recordIds());
    }

    @Test
    void contentsLeftAtEachSpotAreSavedWithWhatWasThereBefore() {
        FakeNanos clock = new FakeNanos();
        Position chest = new Position("w", 5, 5, 5);
        Position stone = new Position("w", 6, 6, 6);
        Position failed = new Position("w", 7, 7, 7);
        List<RollbackStep> steps = List.of(
                new AddItems(chest, "minecraft:diamond", 3, 0, 1),
                new AddItems(chest, "minecraft:gold_ingot", 3, 0, 2),
                new SetBlock(stone, "minecraft:stone", 0, 3),
                new AddItems(failed, "minecraft:dirt", 1, 0, 4),
                new AddItems(chest, "minecraft:emerald", 1, 0, 5));
        RollbackProgress p = new RollbackProgress(steps, clock::get);
        p.runTick(1000, s -> switch ((int) s.recordId()) {
            // the first change takes the snapshot and the contents before it
            case 1 -> StepResult.applied(new Snapshot(chest, "minecraft:chest", new byte[] {1}))
                    .withContents(chest, "before", "after1");
            // later steps there do not know what was there before
            case 2 -> StepResult.applied().withContents(chest, null, "after2");
            // a spot with no container before or after needs no check
            case 3 -> StepResult.applied(new Snapshot(stone, "minecraft:air", null))
                    .withContents(stone, ContentsHash.NONE, ContentsHash.NONE);
            case 4 -> StepResult.noContainer();
            default -> StepResult.applied().withContents(chest, null, "after3");
        });
        Unsaved first = p.takeUnsaved();
        assertEquals(List.of(new ContentsHash.Check(chest, "before", "after3")), first.contents());

        // across saves the contents before stay known; the newest left wins
        RollbackProgress q = new RollbackProgress(List.of(steps.get(0), steps.get(1)), clock::get);
        q.runTick(0, s -> StepResult.applied(new Snapshot(chest, "minecraft:chest", null))
                .withContents(chest, "before", "after1"));
        assertEquals(List.of(new ContentsHash.Check(chest, "before", "after1")), q.takeUnsaved().contents());
        q.runTick(0, s -> StepResult.applied().withContents(chest, null, "after2"));
        assertEquals(List.of(new ContentsHash.Check(chest, "before", "after2")), q.takeUnsaved().contents());
    }

    @Test
    void contentsOfASpotWithoutSnapshotOrOfAFailedStepAreNotSaved() {
        FakeNanos clock = new FakeNanos();
        Position chest = new Position("w", 5, 5, 5);
        RollbackProgress p = new RollbackProgress(List.of(new AddItems(chest, "minecraft:diamond", 3, 0, 1),
                new AddItems(chest, "minecraft:diamond", 3, 0, 2)), clock::get);
        p.runTick(1000, s -> s.recordId() == 1
                // already as recorded: nothing changed, no snapshot, so undo never goes there
                ? StepResult.applied().withContents(chest, "x", "x")
                : new StepResult(false, List.of(), false, 0, 0, false, false, null));
        assertTrue(p.takeUnsaved().contents().isEmpty());
    }

    @Test
    void aSpotThatHadContentsKeepsGettingChecked() {
        // a chest put back, then a later record there turns it into stone: the check must follow
        FakeNanos clock = new FakeNanos();
        Position spot = new Position("w", 5, 5, 5);
        RollbackProgress p = new RollbackProgress(List.of(new SetBlock(spot, "minecraft:chest", 9, 1),
                new SetBlock(spot, "minecraft:stone", 0, 2)), clock::get);
        p.runTick(0, s -> StepResult.applied(new Snapshot(spot, "minecraft:air", null))
                .withContents(spot, ContentsHash.NONE, "full"));
        assertEquals(List.of(new ContentsHash.Check(spot, ContentsHash.NONE, "full")), p.takeUnsaved().contents());
        p.runTick(0, s -> StepResult.applied().withContents(spot, null, ContentsHash.NONE));
        assertEquals(List.of(new ContentsHash.Check(spot, ContentsHash.NONE, ContentsHash.NONE)),
                p.takeUnsaved().contents());
    }
}
