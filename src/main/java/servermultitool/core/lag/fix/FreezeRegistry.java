package servermultitool.core.lag.fix;

import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Chunks and single block entities whose ticking is skipped. Thread-safe. Freezes only skip ticking and live in
 * memory: they never touch world data and are gone after a restart. Ids are short ({@code c1} for chunks,
 * {@code b1} for block entities); freezing the same thing again returns its existing id.
 *
 * <p>Changes are synchronized. Lookups, which the tick hooks make for every ticking thing while anything is frozen,
 * read a read-only copy of the frozen set ({@link #frozenIn}) that every change rebuilds: no lock and no
 * allocation, one map read per dimension plus a binary search over packed positions.
 */
public final class FreezeRegistry {
    public enum Target { CHUNK, BLOCK_ENTITY }

    /** For a chunk, {@code x}/{@code z} are the chunk coordinates, {@code y} is 0 and {@code what} is empty. */
    public record FrozenEntry(String id, Target target, String dimension, int x, int y, int z, String what) {
    }

    private record Key(Target target, String dimension, long pos) {
    }

    /** A read-only copy of what is frozen in one dimension; it never changes once built. */
    public static final class DimensionFreezes {
        private final long[] chunks;
        private final long[] blockEntities;

        private DimensionFreezes(long[] chunks, long[] blockEntities) {
            this.chunks = chunks;
            this.blockEntities = blockEntities;
        }

        /** @param chunkKey from {@link FreezeRegistry#chunkKey} */
        public boolean isChunkFrozen(long chunkKey) {
            return chunks.length != 0 && Arrays.binarySearch(chunks, chunkKey) >= 0;
        }

        /** @param blockPosKey from {@link FreezeRegistry#blockPosKey} */
        public boolean isBlockEntityFrozen(long blockPosKey) {
            return blockEntities.length != 0 && Arrays.binarySearch(blockEntities, blockPosKey) >= 0;
        }
    }

    /** Dimension id to its frozen set; only dimensions with something frozen are in it. Replaced, never changed. */
    private volatile Map<String, DimensionFreezes> view = Map.of();

    private final Map<String, FrozenEntry> byId = new LinkedHashMap<>();
    private final Map<Key, String> idByKey = new LinkedHashMap<>();
    private int nextChunk = 1;
    private int nextBlockEntity = 1;

    /** Chunk coordinates packed into one long (x in the low 32 bits, z in the high 32 bits). */
    public static long chunkKey(int chunkX, int chunkZ) {
        return (chunkX & 0xFFFFFFFFL) | ((chunkZ & 0xFFFFFFFFL) << 32);
    }

    /** Block coordinates packed into one long (26 bits x, 26 bits z, 12 bits y), as Minecraft packs them. */
    public static long blockPosKey(int x, int y, int z) {
        return ((x & 0x3FFFFFFL) << 38) | ((z & 0x3FFFFFFL) << 12) | (y & 0xFFFL);
    }

    public synchronized String freezeChunk(String dim, int chunkX, int chunkZ) {
        Key key = new Key(Target.CHUNK, dim, chunkKey(chunkX, chunkZ));
        String id = idByKey.get(key);
        if (id == null) {
            id = "c" + nextChunk++;
            add(key, new FrozenEntry(id, Target.CHUNK, dim, chunkX, 0, chunkZ, ""));
        }
        return id;
    }

    public synchronized String freezeBlockEntity(String dim, int x, int y, int z, String what) {
        Key key = new Key(Target.BLOCK_ENTITY, dim, blockPosKey(x, y, z));
        String id = idByKey.get(key);
        if (id == null) {
            id = "b" + nextBlockEntity++;
            add(key, new FrozenEntry(id, Target.BLOCK_ENTITY, dim, x, y, z, what));
        }
        return id;
    }

    private void add(Key key, FrozenEntry entry) {
        idByKey.put(key, entry.id());
        byId.put(entry.id(), entry);
        rebuildView();
    }

    /** Builds a fresh read-only copy of the frozen set; called (under the lock) after every change. */
    private void rebuildView() {
        Map<String, DimensionFreezes> built = new HashMap<>();
        for (Key k : idByKey.keySet()) {
            built.computeIfAbsent(k.dimension(), dim -> new DimensionFreezes(
                    positions(dim, Target.CHUNK), positions(dim, Target.BLOCK_ENTITY)));
        }
        view = Map.copyOf(built);
    }

    private long[] positions(String dim, Target target) {
        return idByKey.keySet().stream().filter(k -> k.target() == target && k.dimension().equals(dim))
                .mapToLong(Key::pos).sorted().toArray();
    }

    /**
     * What is frozen in {@code dim}, or null when nothing is. Lock-free and allocation-free; the copy returned stays
     * the same until the next freeze or unfreeze.
     */
    public DimensionFreezes frozenIn(String dim) {
        return view.get(dim);
    }

    public synchronized boolean unfreeze(String id) {
        FrozenEntry e = byId.remove(id);
        if (e == null) {
            return false;
        }
        long pos = e.target() == Target.CHUNK ? chunkKey(e.x(), e.z()) : blockPosKey(e.x(), e.y(), e.z());
        idByKey.remove(new Key(e.target(), e.dimension(), pos));
        rebuildView();
        return true;
    }

    /** Lock-free; see {@link #frozenIn}. */
    public boolean isChunkFrozen(String dim, long chunkKey) {
        DimensionFreezes f = view.get(dim);
        return f != null && f.isChunkFrozen(chunkKey);
    }

    /** Lock-free; see {@link #frozenIn}. */
    public boolean isBlockEntityFrozen(String dim, long blockPosKey) {
        DimensionFreezes f = view.get(dim);
        return f != null && f.isBlockEntityFrozen(blockPosKey);
    }

    /** All freezes, oldest first. */
    public synchronized List<FrozenEntry> list() {
        return List.copyOf(byId.values());
    }

    public synchronized void clear() {
        byId.clear();
        idByKey.clear();
        rebuildView();
    }

    public synchronized boolean anyFrozen() {
        return !byId.isEmpty();
    }
}
