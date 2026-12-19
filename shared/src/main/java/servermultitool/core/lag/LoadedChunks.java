package servermultitool.core.lag;

import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;

/** Which chunks were loaded when a snapshot was taken: sorted chunk keys per dimension, so a big world stays cheap. */
public final class LoadedChunks {
    private final Map<String, long[]> byDimension = new HashMap<>();

    public LoadedChunks(Set<ChunkRef> chunks) {
        Map<String, Integer> sizes = new HashMap<>();
        chunks.forEach(c -> sizes.merge(c.dimension(), 1, Integer::sum));
        sizes.forEach((dim, n) -> byDimension.put(dim, new long[n]));
        Map<String, Integer> next = new HashMap<>();
        for (ChunkRef c : chunks) {
            byDimension.get(c.dimension())[next.merge(c.dimension(), 1, Integer::sum) - 1] = key(c.chunkX(), c.chunkZ());
        }
        byDimension.values().forEach(Arrays::sort);
    }

    public boolean contains(String dimension, int chunkX, int chunkZ) {
        long[] keys = byDimension.get(dimension);
        return keys != null && Arrays.binarySearch(keys, key(chunkX, chunkZ)) >= 0;
    }

    private static long key(int chunkX, int chunkZ) {
        return ((long) chunkX << 32) | (chunkZ & 0xFFFFFFFFL);
    }
}
