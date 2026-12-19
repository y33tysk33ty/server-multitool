package servermultitool.core.lag;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashMap;
import java.util.Map;
import java.util.OptionalLong;
import org.junit.jupiter.api.Test;

class SnapshotTest {
    @Test
    void perChunkKeepsOnlyTheTwoHundredBusiestChunks() {
        Map<ChunkRef, Map<Category, Integer>> chunks = new HashMap<>();
        for (int i = 1; i <= 250; i++) {
            // total = i + 2 * i, distinct per chunk, split across categories
            chunks.put(new ChunkRef("overworld", i, 0), Map.of(Category.MOBS, i, Category.BLOCK_ENTITIES, 2 * i));
        }
        Snapshot s = new Snapshot(
                0, Map.of(), Map.of(), chunks, Map.of(), new MemoryReading(1, 2, 3, 0, OptionalLong.empty()));

        assertEquals(200, s.perChunk().size());
        for (int i = 1; i <= 50; i++) {
            assertFalse(s.perChunk().containsKey(new ChunkRef("overworld", i, 0)), "small chunk " + i + " kept");
        }
        for (int i = 51; i <= 250; i++) {
            assertTrue(s.perChunk().containsKey(new ChunkRef("overworld", i, 0)), "busy chunk " + i + " dropped");
        }
    }
}
