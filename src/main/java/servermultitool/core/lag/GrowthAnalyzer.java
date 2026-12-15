package servermultitool.core.lag;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Compares two snapshots and lists what grew a lot. */
public final class GrowthAnalyzer {
    static final int MAX_RESULTS = 10;
    static final int ENTITY_MIN_ADDED = 100;
    static final int BLOCK_ENTITY_MIN_ADDED = 50;
    static final int CHUNKS_MIN_ADDED = 200;

    private GrowthAnalyzer() {}

    public static List<Growth> analyze(Snapshot older, Snapshot newer) {
        long minutes = (newer.timeMillis() - older.timeMillis()) / 60_000L;
        List<Growth> out = new ArrayList<>();

        for (Map.Entry<String, Integer> e : newer.entitiesByType().entrySet()) {
            int from = older.entitiesByType().getOrDefault(e.getKey(), 0);
            if (doubled(from, e.getValue(), ENTITY_MIN_ADDED)) {
                out.add(new Growth(e.getKey(), Optional.empty(), from, e.getValue(), minutes));
            }
        }
        for (Map.Entry<String, Integer> e : newer.blockEntitiesByMod().entrySet()) {
            int from = older.blockEntitiesByMod().getOrDefault(e.getKey(), 0);
            if (doubled(from, e.getValue(), BLOCK_ENTITY_MIN_ADDED)) {
                out.add(new Growth(Growth.BLOCK_ENTITIES_PREFIX + e.getKey(), Optional.empty(), from, e.getValue(), minutes));
            }
        }
        for (Map.Entry<ChunkRef, Map<Category, Integer>> chunk : newer.perChunk().entrySet()) {
            Map<Category, Integer> before = older.perChunk().getOrDefault(chunk.getKey(), Map.of());
            for (Map.Entry<Category, Integer> c : chunk.getValue().entrySet()) {
                int from = before.getOrDefault(c.getKey(), 0);
                int min = c.getKey() == Category.BLOCK_ENTITIES ? BLOCK_ENTITY_MIN_ADDED : ENTITY_MIN_ADDED;
                if (doubled(from, c.getValue(), min)) {
                    out.add(new Growth(c.getKey().name(), Optional.of(chunk.getKey()), from, c.getValue(), minutes));
                }
            }
        }
        for (Map.Entry<String, Integer> e : newer.loadedChunksByDimension().entrySet()) {
            int from = older.loadedChunksByDimension().getOrDefault(e.getKey(), 0);
            int to = e.getValue();
            if (to - from >= CHUNKS_MIN_ADDED && (long) to * 4 >= (long) from * 5) {
                out.add(new Growth(Growth.LOADED_CHUNKS_PREFIX + e.getKey(), Optional.empty(), from, to, minutes));
            }
        }

        out.sort(Comparator.comparingInt((Growth g) -> g.to() - g.from()).reversed()
                .thenComparing(Growth::what)
                .thenComparing(g -> g.where().map(Object::toString).orElse("")));
        return out.size() > MAX_RESULTS ? new ArrayList<>(out.subList(0, MAX_RESULTS)) : out;
    }

    private static boolean doubled(int from, int to, int minAdded) {
        return to >= 2L * from && to - from >= minAdded;
    }
}
