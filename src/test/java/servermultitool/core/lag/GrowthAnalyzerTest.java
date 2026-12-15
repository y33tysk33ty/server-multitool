package servermultitool.core.lag;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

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
