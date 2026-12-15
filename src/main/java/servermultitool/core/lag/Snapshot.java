package servermultitool.core.lag;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Counts only, taken at one moment. perChunk keeps just the busiest chunks so memory stays bounded. */
public record Snapshot(
        long timeMillis,
        Map<String, Integer> entitiesByType,
        Map<String, Integer> blockEntitiesByMod,
        Map<ChunkRef, Map<Category, Integer>> perChunk,
        Map<String, Integer> loadedChunksByDimension,
        MemoryReading memory) {
    public static final int MAX_CHUNKS = 200;

    public Snapshot {
        entitiesByType = Map.copyOf(entitiesByType);
        blockEntitiesByMod = Map.copyOf(blockEntitiesByMod);
        loadedChunksByDimension = Map.copyOf(loadedChunksByDimension);
        perChunk = busiest(perChunk);
    }

    private static Map<ChunkRef, Map<Category, Integer>> busiest(Map<ChunkRef, Map<Category, Integer>> in) {
        List<Map.Entry<ChunkRef, Map<Category, Integer>>> entries = new ArrayList<>(in.entrySet());
        if (entries.size() > MAX_CHUNKS) {
            entries.sort(Comparator.comparingInt(
                    (Map.Entry<ChunkRef, Map<Category, Integer>> e) -> total(e.getValue())).reversed());
            entries = entries.subList(0, MAX_CHUNKS);
        }
        Map<ChunkRef, Map<Category, Integer>> out = new HashMap<>();
        for (Map.Entry<ChunkRef, Map<Category, Integer>> e : entries) {
            out.put(e.getKey(), Map.copyOf(e.getValue()));
        }
        return Map.copyOf(out);
    }

    private static int total(Map<Category, Integer> counts) {
        int sum = 0;
        for (int v : counts.values()) {
            sum += v;
        }
        return sum;
    }
}
