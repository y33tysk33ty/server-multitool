package servermultitool.core.lag;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import org.junit.jupiter.api.Test;

class GrowthAnalyzerTest {
    private static final long MIN = 60_000L;
    private static final ChunkRef NETHER = new ChunkRef("minecraft:the_nether", 7, -22);

    private static Snapshot snap(
            long t,
            Map<String, Integer> types,
            Map<String, Integer> mods,
            Map<ChunkRef, Map<Category, Integer>> chunks,
            Map<String, Integer> loaded) {
        return new Snapshot(t, types, mods, chunks, loaded, new MemoryReading(1, 2, 3, 0, OptionalLong.empty()));
    }

    private static Snapshot chunksOnly(long t, Map<ChunkRef, Map<Category, Integer>> chunks) {
        return snap(t, Map.of(), Map.of(), chunks, Map.of());
    }

    @Test
    void itemPileInOneChunkIsListed() {
        Snapshot older = chunksOnly(0, Map.of(NETHER, Map.of(Category.ITEMS, 50)));
        Snapshot newer = chunksOnly(40 * MIN, Map.of(NETHER, Map.of(Category.ITEMS, 4000)));
        List<Growth> out = GrowthAnalyzer.analyze(older, newer);
        assertEquals(new Growth("ITEMS", Optional.of(NETHER), 50, 4000, 40), out.get(0));
    }

    @Test
    void comparesWithTheFreshCountWhenThereIsOne() {
        SnapshotHistory history = new SnapshotHistory(5);
        history.add(chunksOnly(0, Map.of()));
        history.add(chunksOnly(4 * MIN, Map.of(NETHER, Map.of(Category.ITEMS, 5000))));
        Duration window = Duration.ofMinutes(30);
        // the items are gone again since the last snapshot
        assertTrue(GrowthAnalyzer.since(history, Optional.of(chunksOnly(6 * MIN, Map.of())), history.newest(), window, 6 * MIN).isEmpty());
        // something new piled up since the last snapshot
        Snapshot mobs = chunksOnly(6 * MIN, Map.of(NETHER, Map.of(Category.MOBS, 500)));
        assertEquals(List.of(new Growth("MOBS", Optional.of(NETHER), 0, 500, 6)),
                GrowthAnalyzer.since(history, Optional.of(mobs), history.oldestWithin(window, 6 * MIN), window, 6 * MIN));
        // no fresh count: the newest snapshot is the best there is
        assertEquals(List.of(new Growth("ITEMS", Optional.of(NETHER), 0, 5000, 4)),
                GrowthAnalyzer.since(history, Optional.empty(), Optional.empty(), window, 6 * MIN));
    }

    private static Snapshot loaded(long t, int chunks, Map<String, Integer> mods) {
        return snap(t, Map.of(), mods, Map.of(), Map.of("overworld", chunks));
    }

    @Test
    void baselineSkipsACountFromBeforeTheChunksLoaded() {
        // seen on a real world: the first count ran right after the start, so every machine "grew" from 0
        SnapshotHistory history = new SnapshotHistory(5);
        Duration window = Duration.ofMinutes(30);
        assertTrue(GrowthAnalyzer.baseline(history, window, 0, 1000).isEmpty());
        Snapshot atStart = loaded(0, 20, Map.of());
        Snapshot running = loaded(5 * MIN, 900, Map.of("create", 1239));
        history.add(atStart);
        assertEquals(Optional.of(atStart), GrowthAnalyzer.baseline(history, window, 3 * MIN, 1000)); // all there is
        history.add(running);
        history.add(loaded(10 * MIN, 1000, Map.of("create", 1239)));
        assertEquals(Optional.of(running), GrowthAnalyzer.baseline(history, window, 12 * MIN, 1000));
        // machines compare with the baseline, the number of loaded chunks still with the oldest count
        Snapshot fresh = loaded(12 * MIN, 1000, Map.of("create", 1239));
        assertEquals(List.of(new Growth("LOADED_CHUNKS:overworld", Optional.empty(), 20, 1000, 12)),
                GrowthAnalyzer.since(history, Optional.of(fresh), Optional.of(running), window, 12 * MIN));
    }

    @Test
    void chunkLeftOutOfTheOlderSnapshotDoesNotCountFromZero() {
        Map<ChunkRef, Map<Category, Integer>> many = new HashMap<>();
        for (int i = 0; i < Snapshot.MAX_CHUNKS; i++) {
            many.put(new ChunkRef("overworld", i, 0), Map.of(Category.BLOCK_ENTITIES, 500));
        }
        many.put(NETHER, Map.of(Category.BLOCK_ENTITIES, 400)); // not among the 200 busiest, so it is left out
        Snapshot older = chunksOnly(0, many);
        assertEquals(400, older.largestLeftOut());
        assertTrue(GrowthAnalyzer.analyze(older, chunksOnly(MIN, Map.of(NETHER, Map.of(Category.BLOCK_ENTITIES, 600))))
                .isEmpty());
        assertEquals(1, GrowthAnalyzer.analyze(older,
                chunksOnly(MIN, Map.of(NETHER, Map.of(Category.BLOCK_ENTITIES, 900)))).size());
    }

    @Test
    void nothingGrewWithoutAnOlderSnapshotInTheWindow() {
        SnapshotHistory history = new SnapshotHistory(5);
        Optional<Snapshot> fresh = Optional.of(chunksOnly(60 * MIN, Map.of(NETHER, Map.of(Category.ITEMS, 5000))));
        assertTrue(GrowthAnalyzer.since(history, fresh, Optional.empty(), Duration.ofMinutes(30), 60 * MIN).isEmpty());
        history.add(chunksOnly(0, Map.of()));
        assertTrue(GrowthAnalyzer.since(history, fresh, Optional.empty(), Duration.ofMinutes(30), 60 * MIN).isEmpty());
    }

    @Test
    void smallChangesIgnored() {
        Snapshot older = snap(0, Map.of("a", 50, "b", 200), Map.of(), Map.of(), Map.of());
        Snapshot newer = snap(MIN, Map.of("a", 90, "b", 350), Map.of(), Map.of(), Map.of());
        assertTrue(GrowthAnalyzer.analyze(older, newer).isEmpty());
    }

    @Test
    void atMostTenSortedBySize() {
        Map<String, Integer> before = new HashMap<>();
        Map<String, Integer> after = new HashMap<>();
        for (int i = 0; i < 15; i++) {
            before.put("t" + i, 10);
            after.put("t" + i, 200 + i * 10);
        }
        List<Growth> out = GrowthAnalyzer.analyze(
                snap(0, before, Map.of(), Map.of(), Map.of()), snap(MIN, after, Map.of(), Map.of(), Map.of()));
        assertEquals(10, out.size());
        assertEquals("t14", out.get(0).what());
        for (int i = 1; i < out.size(); i++) {
            assertTrue(out.get(i - 1).to() - out.get(i - 1).from() >= out.get(i).to() - out.get(i).from());
        }
    }

    @Test
    void newChunkCountsFromZero() {
        Snapshot older = chunksOnly(0, Map.of());
        Snapshot newer = chunksOnly(10 * MIN, Map.of(NETHER, Map.of(Category.ITEMS, 300)));
        List<Growth> out = GrowthAnalyzer.analyze(older, newer);
        assertEquals(1, out.size());
        assertEquals(0, out.get(0).from());
        assertEquals(300, out.get(0).to());
    }

    @Test
    void blockEntitiesPerModUseLowerThreshold() {
        Snapshot older = snap(0, Map.of(), Map.of("create", 10, "other", 10), Map.of(), Map.of());
        Snapshot newer = snap(5 * MIN, Map.of(), Map.of("create", 70, "other", 40), Map.of(), Map.of());
        List<Growth> out = GrowthAnalyzer.analyze(older, newer);
        assertEquals(1, out.size());
        assertEquals("BLOCK_ENTITIES:create", out.get(0).what());
        assertTrue(out.get(0).where().isEmpty());
    }

    @Test
    void loadedChunksNeedQuarterAndTwoHundred() {
        Snapshot older = snap(0, Map.of(), Map.of(), Map.of(), Map.of("overworld", 1000, "nether", 100, "end", 4000));
        Snapshot newer = snap(30 * MIN, Map.of(), Map.of(), Map.of(), Map.of("overworld", 1300, "nether", 200, "end", 4400));
        List<Growth> out = GrowthAnalyzer.analyze(older, newer);
        assertEquals(1, out.size());
        assertEquals(new Growth("LOADED_CHUNKS:overworld", Optional.empty(), 1000, 1300, 30), out.get(0));
    }
}
