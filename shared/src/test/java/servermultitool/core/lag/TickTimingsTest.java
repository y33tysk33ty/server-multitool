package servermultitool.core.lag;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import servermultitool.core.lag.fix.FreezeRegistry;

class TickTimingsTest {
    private static Subject be(String type, int x, int y, int z) {
        return new Subject(Subject.Kind.BLOCK_ENTITY, type, type.substring(0, type.indexOf(':')),
                "minecraft:overworld", x, y, z);
    }

    @Test
    void addsUpPerSubject() {
        TickTimings t = new TickTimings();
        Subject s = be("mod:x", 1, 2, 3);
        t.add(s, 100);
        t.add(s, 50);
        assertEquals(Map.of(s, 150L), t.totals());
        assertFalse(t.overflowed());
    }

    @Test
    void unseenKindsAreListedAsNotMeasured() {
        TickTimings t = new TickTimings();
        assertEquals(Set.of(Subject.Kind.BLOCK_ENTITY, Subject.Kind.ENTITY, Subject.Kind.MOD_HANDLER),
                t.unseenKinds());
        t.markSeen(Subject.Kind.BLOCK_ENTITY);
        assertEquals(Set.of(Subject.Kind.ENTITY, Subject.Kind.MOD_HANDLER), t.unseenKinds());
    }

    @Test
    void tickEventTimeMarksModHandlersSeen() {
        TickTimings t = new TickTimings();
        t.addTickEventNanos(5);
        assertFalse(t.unseenKinds().contains(Subject.Kind.MOD_HANDLER));
    }

    @Test
    void neverSeenTickEventsMeanTheHookIsMissing() {
        TickTimings t = new TickTimings();
        assertEquals(Set.of(Subject.Kind.MOD_HANDLER), t.hooksMissing());
        t.addTickEventNanos(5);
        assertEquals(Set.of(), t.hooksMissing());
    }

    @Test
    void unseenKindWithoutProofOfAWorkingHookIsUnconfirmed() {
        TickTimings t = new TickTimings();
        assertEquals(Set.of(Subject.Kind.BLOCK_ENTITY, Subject.Kind.ENTITY), t.unconfirmedKinds());
        assertEquals(Set.of(), t.notTickingKinds());
    }

    @Test
    void unseenKindWithAWorkingHookIsJustNotTicking() {
        TickTimings t = new TickTimings();
        t.setHooksKnownWorking(Set.of(Subject.Kind.BLOCK_ENTITY));
        assertEquals(Set.of(Subject.Kind.BLOCK_ENTITY), t.notTickingKinds());
        assertEquals(Set.of(Subject.Kind.ENTITY), t.unconfirmedKinds());
    }

    @Test
    void seenKindsAreNeitherNotTickingNorUnconfirmed() {
        TickTimings t = new TickTimings();
        t.setHooksKnownWorking(Set.of(Subject.Kind.BLOCK_ENTITY));
        t.add(be("mod:x", 1, 2, 3), 5);
        assertEquals(Set.of(), t.notTickingKinds());
        assertEquals(Set.of(Subject.Kind.ENTITY), t.unconfirmedKinds());
        assertEquals(Set.of(Subject.Kind.BLOCK_ENTITY), t.seenKinds());
    }

    @Test
    void addMarksItsKindSeen() {
        TickTimings t = new TickTimings();
        t.add(new Subject(Subject.Kind.ENTITY, "minecraft:cow", "minecraft", "minecraft:overworld", 0, 64, 0), 5);
        assertEquals(Set.of(Subject.Kind.BLOCK_ENTITY, Subject.Kind.MOD_HANDLER), t.unseenKinds());
    }

    @Test
    void overflowFoldsIntoTypeBucketOfThatArea() {
        TickTimings t = new TickTimings(2);
        Subject a = be("mod:x", 0, 0, 0);
        Subject b = be("mod:x", 1, 0, 0);
        Subject c = be("mod:x", 2, 0, 0);
        t.add(a, 10);
        t.add(b, 20);
        t.add(c, 30);
        t.add(a, 1); // known subjects still add up after the cap
        // all past-the-cap machines of a type in one 16x16x16 area share a bucket placed in the middle of it
        Subject bucket = new Subject(Subject.Kind.BLOCK_ENTITY_TYPE, "mod:x", "mod", c.dimension(), 8, 8, 8);
        assertEquals(Map.of(a, 11L, b, 20L, bucket, 30L), t.totals());
        assertTrue(t.overflowed());
    }

    @Test
    void overflowedEntitiesFoldIntoTheirEntityType() {
        TickTimings t = new TickTimings(1);
        t.add(new Subject(Subject.Kind.ENTITY, "minecraft:cow", "minecraft", "minecraft:overworld", 0, 64, 0), 5);
        t.add(new Subject(Subject.Kind.ENTITY, "minecraft:pig", "minecraft", "minecraft:overworld", 9, 64, 9), 7);
        assertEquals(7L, t.totals().get(
                new Subject(Subject.Kind.ENTITY_TYPE, "minecraft:pig", "minecraft", "minecraft:overworld", 8, 72, 8)));
    }

    @Test
    void tooManyAreasFoldIntoOneBucketPerType() {
        TickTimings t = new TickTimings(1);
        t.add(be("mod:x", 0, 0, 0), 1);
        t.add(be("mod:x", 16, 0, 0), 2); // the area buckets get as much room again as the cap: one here
        t.add(be("mod:x", 32, 0, 0), 4);
        t.add(be("mod:x", -1, -1, 0), 8);
        Subject everywhereElse = new Subject(Subject.Kind.BLOCK_ENTITY_TYPE, "mod:x", "mod", "", 0, 0, 0);
        assertEquals(12L, t.totals().get(everywhereElse));
        assertEquals(3, t.totals().size());
    }

    @Test
    void slotIsTheSameAccumulatorAddUses() {
        TickTimings t = new TickTimings();
        Subject s = be("mod:x", 1, 2, 3);
        long[] slot = t.slot(s);
        slot[0] += 100;
        t.add(s, 50);
        assertSame(slot, t.slot(s));
        assertEquals(Map.of(s, 150L), t.totals());
        assertEquals(Set.of(Subject.Kind.ENTITY, Subject.Kind.MOD_HANDLER), t.unseenKinds());
    }

    @Test
    void slotFoldsPastTheCapLikeAdd() {
        TickTimings t = new TickTimings(1);
        t.slot(be("mod:x", 0, 0, 0))[0] += 10;
        t.slot(be("mod:x", 1, 0, 0))[0] += 20;
        t.slot(be("mod:x", 2, 0, 0))[0] += 30;
        Subject bucket = new Subject(Subject.Kind.BLOCK_ENTITY_TYPE, "mod:x", "mod", be("mod:x", 0, 0, 0).dimension(),
                8, 8, 8);
        assertEquals(Map.of(be("mod:x", 0, 0, 0), 10L, bucket, 50L), t.totals());
        assertTrue(t.overflowed());
    }

    @Test
    void tickEventNanosAddUp() {
        TickTimings t = new TickTimings();
        t.addTickEventNanos(3);
        t.addTickEventNanos(4);
        assertEquals(7L, t.tickEventNanos());
    }

    @Test
    void chunkKeyMatchesTheFreezeRegistryPacking() {
        Subject s = be("mod:x", -17, 70, 33);
        assertEquals(FreezeRegistry.chunkKey(-2, 2), s.chunkKey()); // -17 >> 4 == -2, 33 >> 4 == 2
        assertTrue(s.hasPosition());
    }
}
