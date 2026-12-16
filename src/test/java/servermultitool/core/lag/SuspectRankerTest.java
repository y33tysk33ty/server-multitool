package servermultitool.core.lag;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;

class SuspectRankerTest {
    private static final String DIM = "minecraft:overworld";
    private static final long MS = 1_000_000L;
    private static final SuspectRanker.NearbyLookup NOBODY = new SuspectRanker.NearbyLookup() {
        public List<String> playersNear(Subject s) {
            return List.of();
        }

        public Optional<String> lastInteractor(Subject s) {
            return Optional.empty();
        }
    };

    private static Subject be(String type, int x, int z) {
        return new Subject(Subject.Kind.BLOCK_ENTITY, type, type.substring(0, type.indexOf(':')), DIM, x, 64, z);
    }

    private static Subject entity(String type, int x, int z) {
        return new Subject(Subject.Kind.ENTITY, type, type.substring(0, type.indexOf(':')), DIM, x, 64, z);
    }

    private static TickTimings seenTimings() {
        TickTimings t = new TickTimings();
        t.markSeen(Subject.Kind.BLOCK_ENTITY);
        t.markSeen(Subject.Kind.ENTITY);
        t.markSeen(Subject.Kind.MOD_HANDLER);
        return t;
    }

    private static Findings rank(TickTimings t, List<Growth> growth, SuspectRanker.NearbyLookup n) {
        return SuspectRanker.rank(t, 1000 * MS, 30, growth, Set.of(), n);
    }

    @Test
    void topBlockEntityRankedWithShare() {
        TickTimings t = seenTimings();
        t.add(be("mod:machine", 5, 5), 400 * MS);
        Findings f = rank(t, List.of(), NOBODY);
        Suspect top = f.suspects().get(0);
        assertEquals(Subject.Kind.BLOCK_ENTITY, top.subject().kind());
        assertEquals(40.0, top.sharePercent(), 1e-9);
        assertEquals(Confidence.HIGH, top.confidence());
        assertEquals(List.of(), top.fixes());
        assertFalse(f.spreadOut());
        assertEquals(40.0, f.measuredSharePercent(), 1e-9);
    }

    @Test
    void sharesNeverShowOverOneHundredPercent() {
        // tick-event time can include work the tick-time base left out (or overlap it): never show over 100 %
        TickTimings t = seenTimings();
        t.addTickEventNanos(3400 * MS);
        t.add(new Subject(Subject.Kind.MOD_HANDLER, "curvy_pipes", "curvy_pipes", "", 0, 0, 0), 3400 * MS);
        Findings f = rank(t, List.of(), NOBODY);
        assertFalse(f.suspects().isEmpty());
        for (Suspect s : f.suspects()) {
            assertTrue(s.sharePercent() <= 100.0, s.subject().id() + " shows " + s.sharePercent());
        }
        assertEquals(100.0, f.suspects().get(0).sharePercent(), 1e-9);
        assertTrue(f.measuredSharePercent() <= 100.0);
    }

    @Test
    void shortInvestigationNeverHigh() {
        TickTimings t = seenTimings();
        t.add(be("mod:machine", 5, 5), 400 * MS);
        Findings f = SuspectRanker.rank(t, 1000 * MS, 10, List.of(), Set.of(), NOBODY);
        assertEquals(Confidence.MEDIUM, f.suspects().get(0).confidence());
    }

    @Test
    void entityTypeGroupsSumAcrossEntities() {
        TickTimings t = seenTimings();
        for (int i = 0; i < 300; i++) {
            t.add(entity("minecraft:zombie", 100 + (i % 3), 100), MS);
        }
        Findings f = rank(t, List.of(), NOBODY);
        Suspect zombies = f.suspects().stream()
                .filter(s -> s.subject().kind() == Subject.Kind.ENTITY_TYPE).findFirst().orElseThrow();
        assertEquals("minecraft:zombie", zombies.subject().id());
        assertEquals(30.0, zombies.sharePercent(), 1e-9);
        assertEquals(DIM, zombies.subject().dimension());
        assertEquals(6, zombies.subject().x() >> 4);
        assertEquals(6, zombies.subject().z() >> 4);
    }

    @Test
    void entityTypeLocationIsChunkWithMostOfItsTime() {
        TickTimings t = seenTimings();
        t.add(entity("minecraft:cow", 0, 0), 5 * MS);
        t.add(entity("minecraft:cow", 160, 0), 30 * MS);
        Suspect cows = rank(t, List.of(), NOBODY).suspects().stream()
                .filter(s -> s.subject().kind() == Subject.Kind.ENTITY_TYPE).findFirst().orElseThrow();
        assertEquals(160, cows.subject().x());
    }

    @Test
    void chunkGroupSumsEverythingInIt() {
        TickTimings t = seenTimings();
        t.add(be("a:one", 1, 1), 100 * MS);
        t.add(be("b:two", 2, 2), 100 * MS);
        t.add(entity("minecraft:pig", 3, 3), 100 * MS);
        Suspect chunk = rank(t, List.of(), NOBODY).suspects().stream()
                .filter(s -> s.subject().kind() == Subject.Kind.CHUNK).findFirst().orElseThrow();
        assertEquals(30.0, chunk.sharePercent(), 1e-9);
        // equal costs: the lowest, then the one nearest the chunk's corner
        assertEquals(new Subject(Subject.Kind.CHUNK, "chunk", "", DIM, 1, 64, 1), chunk.subject());
    }

    @Test
    void modHandlerSuspectGetsLikelyChunk() {
        TickTimings t = seenTimings();
        t.add(be("slowmod:a", 1, 1), MS);
        t.add(be("slowmod:b", 33, 1), MS);
        t.add(be("slowmod:c", 34, 2), MS);
        t.add(be("other:d", 100, 100), MS);
        t.add(new Subject(Subject.Kind.MOD_HANDLER, "slowmod", "slowmod", "", 0, 0, 0), 200 * MS);
        Suspect h = rank(t, List.of(), NOBODY).suspects().stream()
                .filter(s -> s.subject().kind() == Subject.Kind.MOD_HANDLER).findFirst().orElseThrow();
        assertEquals(20.0, h.sharePercent(), 1e-9);
        assertEquals(DIM, h.subject().dimension());
        assertEquals(2, h.subject().x() >> 4);
    }

    @Test
    void modHandlerWithoutBlockEntitiesHasNoPosition() {
        TickTimings t = seenTimings();
        t.add(new Subject(Subject.Kind.MOD_HANDLER, "slowmod", "slowmod", "", 0, 0, 0), 200 * MS);
        Suspect h = rank(t, List.of(), NOBODY).suspects().get(0);
        assertFalse(h.subject().hasPosition());
    }

    @Test
    void unsplitTickEventTimeBecomesOneSubject() {
        TickTimings t = seenTimings();
        t.addTickEventNanos(300 * MS);
        Suspect h = rank(t, List.of(), NOBODY).suspects().get(0);
        assertEquals(Subject.Kind.MOD_HANDLER, h.subject().kind());
        assertEquals(SuspectRanker.UNSPLIT_ID, h.subject().id());
        assertEquals(30.0, h.sharePercent(), 1e-9);
    }

    @Test
    void spreadOutWhenNothingAboveTenPercent() {
        TickTimings t = seenTimings();
        for (int i = 0; i < 20; i++) {
            t.add(be("m" + i + ":machine", i * 160, 0), 40 * MS);
        }
        Findings f = rank(t, List.of(), NOBODY);
        assertTrue(f.spreadOut());
        assertTrue(f.suspects().stream().noneMatch(s -> s.confidence() == Confidence.HIGH));
        assertEquals(10, f.suspects().size());
    }

    @Test
    void growthRaisesConfidence() {
        TickTimings t = seenTimings();
        t.add(be("mod:machine", 5, 5), 50 * MS);
        Growth inChunk = new Growth("BLOCK_ENTITIES", Optional.of(new ChunkRef(DIM, 0, 0)), 10, 500, 20);
        Growth elsewhere = new Growth("BLOCK_ENTITIES", Optional.of(new ChunkRef(DIM, 9, 9)), 10, 500, 20);
        Growth byType = new Growth("mod:machine", Optional.empty(), 10, 500, 20);
        Suspect plain = rank(t, List.of(), NOBODY).suspects().get(0);
        assertEquals(Confidence.LOW, plain.confidence());
        Suspect raised = rank(t, List.of(inChunk, elsewhere), NOBODY).suspects().get(0);
        assertEquals(Confidence.MEDIUM, raised.confidence());
        assertEquals(List.of(inChunk), raised.relatedGrowth());
        assertEquals(Confidence.MEDIUM, rank(t, List.of(byType), NOBODY).suspects().get(0).confidence());
        assertNotEquals(Confidence.MEDIUM, rank(t, List.of(elsewhere), NOBODY).suspects().get(0).confidence());
    }

    @Test
    void notMeasuredKindsCarriedThrough() {
        TickTimings t = new TickTimings();
        t.markSeen(Subject.Kind.ENTITY);
        t.setHooksKnownWorking(Set.of(Subject.Kind.BLOCK_ENTITY));
        Findings f = SuspectRanker.rank(t, 1000 * MS, 30, List.of(), Set.of(MemoryFinding.JAVA_MEMORY_PRESSURE),
                NOBODY);
        assertEquals(Set.of(Subject.Kind.MOD_HANDLER), f.notMeasured());
        assertEquals(Set.of(Subject.Kind.BLOCK_ENTITY), f.nothingTicking());
        assertEquals(Set.of(), f.unconfirmed());
        assertEquals(Set.of(MemoryFinding.JAVA_MEMORY_PRESSURE), f.memory());
    }

    @Test
    void nearbyPlayersAreAttachedOnlyToPositionedSuspects() {
        TickTimings t = seenTimings();
        t.add(be("mod:machine", 5, 5), 400 * MS);
        t.add(new Subject(Subject.Kind.MOD_HANDLER, "m", "m", "", 0, 0, 0), 300 * MS);
        List<Subject> asked = new ArrayList<>();
        SuspectRanker.NearbyLookup n = new SuspectRanker.NearbyLookup() {
            public List<String> playersNear(Subject s) {
                asked.add(s);
                return List.of("Alex");
            }

            public Optional<String> lastInteractor(Subject s) {
                return Optional.of("Alex");
            }
        };
        Findings f = rank(t, List.of(), n);
        Suspect machine = f.suspects().stream().filter(s -> s.subject().kind() == Subject.Kind.BLOCK_ENTITY)
                .findFirst().orElseThrow();
        Suspect handler = f.suspects().stream().filter(s -> s.subject().kind() == Subject.Kind.MOD_HANDLER)
                .findFirst().orElseThrow();
        assertEquals(List.of("Alex"), machine.playersNearby());
        assertEquals(Optional.of("Alex"), machine.lastInteractor());
        assertEquals(List.of(), handler.playersNearby());
        assertTrue(asked.stream().allMatch(Subject::hasPosition));
    }

    private static Suspect find(Findings f, Subject.Kind kind, String id) {
        return f.suspects().stream().filter(s -> s.subject().kind() == kind && s.subject().id().equals(id))
                .findFirst().orElseThrow(() -> new AssertionError(kind + " " + id + " not in " + f.suspects()));
    }

    private static boolean has(Findings f, Subject.Kind kind) {
        return f.suspects().stream().anyMatch(s -> s.subject().kind() == kind);
    }

    @Test
    void blockEntityTypeSumsAllInstances() {
        TickTimings t = seenTimings();
        for (int i = 0; i < 160; i++) {
            t.add(be("minecraft:hopper", 16 * 20 + (i % 16), i / 16), MS); // chunk 20,0
        }
        for (int i = 0; i < 40; i++) {
            t.add(be("minecraft:hopper", 16 * 30 + (i % 16), i / 16), MS); // chunk 30,0
        }
        Findings f = rank(t, List.of(), NOBODY);
        Suspect hoppers = find(f, Subject.Kind.BLOCK_ENTITY_TYPE, "minecraft:hopper");
        assertEquals(20.0, hoppers.sharePercent(), 1e-9);
        assertEquals("minecraft", hoppers.subject().modId());
        assertEquals(DIM, hoppers.subject().dimension());
        assertEquals(20, hoppers.subject().x() >> 4);
        assertEquals(0, hoppers.subject().z() >> 4);
        // single hoppers are far below 1 % each and are not listed as causes
        assertFalse(has(f, Subject.Kind.BLOCK_ENTITY));
        assertEquals(200, f.notShown());
    }

    @Test
    void blockEntityTypeIncludesFoldedTime() {
        TickTimings t = new TickTimings(1);
        t.markSeen(Subject.Kind.ENTITY);
        t.add(be("mod:pipe", 0, 0), 50 * MS);
        t.add(be("mod:pipe", 1, 0), 70 * MS); // folded
        Suspect pipes = find(rank(t, List.of(), NOBODY), Subject.Kind.BLOCK_ENTITY_TYPE, "mod:pipe");
        assertEquals(12.0, pipes.sharePercent(), 1e-9);
        assertEquals(8, pipes.subject().x());
    }

    @Test
    void foldedMachinesAreNeverShownAsOneMachine() {
        // seen on a real world: "machine pipez:item_pipe (mod pipez), 31.6%" with no place was really thousands of pipes
        TickTimings t = new TickTimings(1);
        t.markSeen(Subject.Kind.ENTITY);
        t.add(be("mod:other", 0, 0), 20 * MS);
        t.add(be("mod:pipe", 500, 500), 200 * MS);
        t.add(be("mod:pipe", 501, 500), 100 * MS);
        Findings f = rank(t, List.of(), NOBODY);
        assertFalse(f.suspects().stream().anyMatch(s -> s.subject().kind() == Subject.Kind.BLOCK_ENTITY
                && s.subject().id().equals("mod:pipe")));
        assertEquals(30.0, find(f, Subject.Kind.BLOCK_ENTITY_TYPE, "mod:pipe").sharePercent(), 1e-9);
        assertEquals(1, f.suspects().stream().filter(s -> s.subject().id().equals("mod:pipe")).count());
    }

    @Test
    void foldedMachinesStillCountForTheirChunkAndPlace() {
        TickTimings t = new TickTimings(1);
        t.markSeen(Subject.Kind.ENTITY);
        t.add(be("mod:pipe", 0, 0), 50 * MS);
        t.add(be("mod:pipe", 500, 500), 200 * MS);
        Findings f = rank(t, List.of(), NOBODY);
        Subject pipes = find(f, Subject.Kind.BLOCK_ENTITY_TYPE, "mod:pipe").subject();
        assertEquals(31, pipes.x() >> 4);
        assertEquals(31, pipes.z() >> 4);
        Suspect chunk = find(f, Subject.Kind.CHUNK, "chunk");
        assertEquals(20.0, chunk.sharePercent(), 1e-9);
        assertEquals(31, chunk.subject().x() >> 4);
    }

    @Test
    void tellsWhenThereWasTooMuchToTimeOneByOne() {
        TickTimings few = seenTimings();
        few.add(be("mod:pipe", 0, 0), 50 * MS);
        assertFalse(rank(few, List.of(), NOBODY).timedInGroups());
        TickTimings many = new TickTimings(1);
        many.add(be("mod:pipe", 0, 0), 50 * MS);
        many.add(be("mod:pipe", 1, 0), 50 * MS);
        assertTrue(rank(many, List.of(), NOBODY).timedInGroups());
    }

    @Test
    void chunkTypeAndHandlerLinesPointAtTheCostliestThingThere() {
        TickTimings t = seenTimings();
        t.add(new Subject(Subject.Kind.BLOCK_ENTITY, "mod:pipe", "mod", DIM, 35, -20, 35), 10 * MS);
        t.add(new Subject(Subject.Kind.BLOCK_ENTITY, "mod:pipe", "mod", DIM, 37, 113, 40), 100 * MS);
        t.add(new Subject(Subject.Kind.MOD_HANDLER, "mod", "mod", "", 0, 0, 0), 50 * MS);
        Findings f = rank(t, List.of(), NOBODY);
        for (Subject s : List.of(find(f, Subject.Kind.BLOCK_ENTITY_TYPE, "mod:pipe").subject(),
                find(f, Subject.Kind.CHUNK, "chunk").subject(), find(f, Subject.Kind.MOD_HANDLER, "mod").subject())) {
            assertEquals(List.of(37, 113, 40), List.of(s.x(), s.y(), s.z()), s.kind().name());
        }
    }

    @Test
    void chunkLinePointsAtTheCostliestKindOfThingNotOneOddMachine() {
        // seen on a real world: 4,000 cheap hoppers in the sky, but the line pointed at one machine deep underground
        TickTimings t = seenTimings();
        t.add(new Subject(Subject.Kind.BLOCK_ENTITY, "mod:drill", "mod", DIM, 1, -2, 1), 30 * MS);
        for (int i = 0; i < 16; i++) {
            t.add(new Subject(Subject.Kind.BLOCK_ENTITY, "minecraft:hopper", "minecraft", DIM, i, 262, 5), 10 * MS);
        }
        Subject chunk = find(rank(t, List.of(), NOBODY), Subject.Kind.CHUNK, "chunk").subject();
        assertEquals(List.of(0, 262, 5), List.of(chunk.x(), chunk.y(), chunk.z()));
    }

    @Test
    void mobTypeLinePointsAtTheCostliestMob() {
        TickTimings t = seenTimings();
        t.add(new Subject(Subject.Kind.ENTITY, "minecraft:cow", "minecraft", DIM, 35, 40, 35), 10 * MS);
        t.add(new Subject(Subject.Kind.ENTITY, "minecraft:cow", "minecraft", DIM, 36, 41, 36), 90 * MS);
        Subject cows = find(rank(t, List.of(), NOBODY), Subject.Kind.ENTITY_TYPE, "minecraft:cow").subject();
        assertEquals(List.of(36, 41, 36), List.of(cows.x(), cows.y(), cows.z()));
    }

    @Test
    void singleBlockEntityOfATypeGetsNoTypeLine() {
        TickTimings t = seenTimings();
        t.add(be("mod:machine", 5, 5), 400 * MS);
        assertFalse(has(rank(t, List.of(), NOBODY), Subject.Kind.BLOCK_ENTITY_TYPE));
    }

    @Test
    void modLineSumsEverythingFromThatMod() {
        TickTimings t = seenTimings();
        t.add(be("mekanism:chamber", 1, 1), 60 * MS);
        t.add(be("mekanism:chamber", 2, 1), 60 * MS);
        t.add(be("mekanism:pipe", 40, 40), 30 * MS);
        t.add(entity("mekanism:robit", 80, 80), 20 * MS);
        t.add(new Subject(Subject.Kind.MOD_HANDLER, "mekanism", "mekanism", "", 0, 0, 0), 30 * MS);
        t.add(be("minecraft:hopper", 200, 200), 100 * MS);
        t.add(be("minecraft:furnace", 300, 300), 100 * MS);
        t.add(entity("minecraft:cow", 400, 400), 100 * MS);
        Findings f = rank(t, List.of(), NOBODY);
        Suspect mek = find(f, Subject.Kind.MOD, "mekanism");
        assertEquals(20.0, mek.sharePercent(), 1e-9);
        assertEquals("mekanism", mek.subject().modId());
        assertFalse(mek.subject().hasPosition());
        assertTrue(f.suspects().stream().noneMatch(s -> s.subject().kind() == Subject.Kind.MOD
                && s.subject().id().equals("minecraft")), "the game itself is not a mod line");
    }

    @Test
    void modWithOneKindOfThingGetsNoSeparateModLine() {
        TickTimings t = seenTimings();
        t.add(be("mekanism:chamber", 1, 1), 60 * MS);
        t.add(be("mekanism:chamber", 2, 1), 60 * MS);
        assertFalse(has(rank(t, List.of(), NOBODY), Subject.Kind.MOD));
    }

    @Test
    void suspectsUnderOnePercentAreNotListed() {
        TickTimings t = seenTimings();
        t.add(be("a:big", 0, 0), 300 * MS);
        t.add(be("b:small", 500, 500), 9 * MS);
        t.add(be("c:ok", 900, 900), 10 * MS);
        Findings f = rank(t, List.of(), NOBODY);
        assertEquals(List.of("a:big", "c:ok"), f.suspects().stream().map(s -> s.subject().id()).toList());
        assertEquals(1, f.notShown());
    }

    @Test
    void chunkGrowthAttachesOnlyToTheSameKindOfThing() {
        ChunkRef c = new ChunkRef(DIM, 0, 0);
        Growth items = new Growth("ITEMS", Optional.of(c), 0, 23150, 25);
        Growth mobs = new Growth("MOBS", Optional.of(c), 0, 300, 25);
        Growth others = new Growth("OTHER_ENTITIES", Optional.of(c), 0, 300, 25);
        Growth machines = new Growth("BLOCK_ENTITIES", Optional.of(c), 0, 300, 25);
        TickTimings t = seenTimings();
        t.add(entity("minecraft:item", 1, 1), 300 * MS);
        t.add(entity("minecraft:marker", 2, 2), 100 * MS);
        t.add(entity("minecraft:zombie", 3, 3), 100 * MS);
        t.add(be("minecraft:hopper", 4, 4), 100 * MS);
        SuspectRanker.NearbyLookup zombiesAreMobs = new SuspectRanker.NearbyLookup() {
            public List<String> playersNear(Subject s) {
                return List.of();
            }

            public Optional<String> lastInteractor(Subject s) {
                return Optional.empty();
            }

            public boolean isMobType(String typeId) {
                return typeId.equals("minecraft:zombie");
            }
        };
        Findings f = rank(t, List.of(items, mobs, others, machines), zombiesAreMobs);
        assertEquals(List.of(items), find(f, Subject.Kind.ENTITY_TYPE, "minecraft:item").relatedGrowth());
        assertEquals(List.of(others), find(f, Subject.Kind.ENTITY_TYPE, "minecraft:marker").relatedGrowth());
        assertEquals(List.of(mobs), find(f, Subject.Kind.ENTITY_TYPE, "minecraft:zombie").relatedGrowth());
        assertEquals(List.of(machines), find(f, Subject.Kind.BLOCK_ENTITY, "minecraft:hopper").relatedGrowth());
        assertEquals(List.of(items, mobs, others, machines), find(f, Subject.Kind.CHUNK, "chunk").relatedGrowth());
    }

    @Test
    void modBlockEntityGrowthAttachesToThatModsThings() {
        Growth mek = new Growth("BLOCK_ENTITIES:mekanism", Optional.empty(), 0, 1024, 25);
        TickTimings t = seenTimings();
        t.add(be("mekanism:chamber", 1, 1), 60 * MS);
        t.add(be("mekanism:chamber", 2, 1), 60 * MS);
        t.add(be("other:thing", 300, 300), 60 * MS);
        Findings f = rank(t, List.of(mek), NOBODY);
        assertEquals(List.of(mek), find(f, Subject.Kind.BLOCK_ENTITY_TYPE, "mekanism:chamber").relatedGrowth());
        assertEquals(List.of(), find(f, Subject.Kind.BLOCK_ENTITY, "other:thing").relatedGrowth());
    }

    @Test
    void noTimeMeansNoSuspects() {
        Findings f = SuspectRanker.rank(seenTimings(), 0, 30, List.of(), Set.of(), NOBODY);
        assertTrue(f.suspects().isEmpty());
        assertTrue(f.spreadOut());
        assertEquals(0.0, f.measuredSharePercent());
    }
}
