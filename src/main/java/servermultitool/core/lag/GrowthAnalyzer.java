package servermultitool.core.lag;

import java.time.Duration;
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

    /**
     * What machines, mobs and items are compared with: the oldest snapshot in the window that already had most (80 %)
     * of today's chunks loaded, since a chunk that only loads is not growth; else the newest snapshot there is.
     */
    public static Optional<Snapshot> baseline(SnapshotHistory history, Duration window, long nowMillis,
                                              int loadedNow) {
        long limit = nowMillis - window.toMillis();
        for (Snapshot s : history.all()) {
            if (s.timeMillis() >= limit && s.loadedChunkCount() * 5L >= loadedNow * 4L) {
                return Optional.of(s);
            }
        }
        return history.newest().filter(s -> s.timeMillis() >= limit);
    }

    /**
     * What grew inside the window, up to {@code fresh}: a count taken just now, of the chunks that were already loaded
     * at {@code baseline}. Without those two it compares the oldest and the newest snapshot, which may be a few minutes
     * old. The number of loaded chunks is always compared with the oldest snapshot.
     */
    public static List<Growth> since(SnapshotHistory history, Optional<Snapshot> fresh, Optional<Snapshot> baseline, Duration window,
                                     long nowMillis) {
        Optional<Snapshot> older = history.oldestWithin(window, nowMillis);
        Optional<Snapshot> newer = fresh.or(history::newest);
        if (older.isEmpty() || newer.isEmpty() || older.get() == newer.get()) {
            return List.of();
        }
        boolean likeForLike = fresh.isPresent() && baseline.isPresent();
        return biggest(things(likeForLike ? baseline.get() : older.get(), newer.get()),
                loadedChunks(older.get(), newer.get()));
    }

    public static List<Growth> analyze(Snapshot older, Snapshot newer) {
        return biggest(things(older, newer), loadedChunks(older, newer));
    }

    /** Entities and machines, in total and per chunk. */
    private static List<Growth> things(Snapshot older, Snapshot newer) {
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
            Map<Category, Integer> before = older.perChunk().get(chunk.getKey());
            // a chunk the older snapshot left out had at most this many things then: never claim it grew from 0
            int unknown = before == null ? older.largestLeftOut() : 0;
            for (Map.Entry<Category, Integer> c : chunk.getValue().entrySet()) {
                int from = before == null ? unknown : before.getOrDefault(c.getKey(), 0);
                int min = c.getKey() == Category.BLOCK_ENTITIES ? BLOCK_ENTITY_MIN_ADDED : ENTITY_MIN_ADDED;
                if (doubled(from, c.getValue(), min)) {
                    out.add(new Growth(c.getKey().name(), Optional.of(chunk.getKey()), from, c.getValue(), minutes));
                }
            }
        }
        return out;
    }

    private static List<Growth> loadedChunks(Snapshot older, Snapshot newer) {
        long minutes = (newer.timeMillis() - older.timeMillis()) / 60_000L;
        List<Growth> out = new ArrayList<>();
        for (Map.Entry<String, Integer> e : newer.loadedChunksByDimension().entrySet()) {
            int from = older.loadedChunksByDimension().getOrDefault(e.getKey(), 0);
            int to = e.getValue();
            if (to - from >= CHUNKS_MIN_ADDED && (long) to * 4 >= (long) from * 5) {
                out.add(new Growth(Growth.LOADED_CHUNKS_PREFIX + e.getKey(), Optional.empty(), from, to, minutes));
            }
        }

        return out;
    }

    private static List<Growth> biggest(List<Growth> things, List<Growth> loadedChunks) {
        List<Growth> out = new ArrayList<>(things);
        out.addAll(loadedChunks);
        out.sort(Comparator.comparingInt((Growth g) -> g.to() - g.from()).reversed()
                .thenComparing(Growth::what)
                .thenComparing(g -> g.where().map(Object::toString).orElse("")));
        return out.size() > MAX_RESULTS ? new ArrayList<>(out.subList(0, MAX_RESULTS)) : out;
    }

    private static boolean doubled(int from, int to, int minAdded) {
        return to >= 2L * from && to - from >= minAdded;
    }
}
