package servermultitool.mc.lag;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ChunkHolder;
import net.minecraft.server.level.ChunkMap;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.ExperienceOrb;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraftforge.fml.util.ObfuscationReflectionHelper;
import net.minecraftforge.registries.ForgeRegistries;
import servermultitool.ServerMultiTool;
import servermultitool.core.lag.BudgetedCursor;
import servermultitool.core.lag.Category;
import servermultitool.core.lag.ChunkRef;
import servermultitool.core.lag.LoadedChunks;
import servermultitool.core.lag.Snapshot;
import servermultitool.core.lag.SnapshotHistory;

/**
 * Takes a count-only {@link Snapshot} every {@code snapshotIntervalMinutes}, spread over ticks with at most about
 * 2 ms of work per tick. For each dimension it takes a cheap copy of the entity references, then counts them in
 * budget-checked slices; then, per dimension, a copy of the chunk-holder references whose block entities are counted
 * the same way; then a {@link MemoryProbe} reading. If the chunk list can't be read, the snapshot simply counts no
 * block entities. Keeps a bounded {@link SnapshotHistory}. Server thread only, except {@link #latest()}.
 */
public final class SnapshotCollector {
    static final long BUDGET_NANOS = 2_000_000L;
    /** A chunk costs more than an entity (all its block entities), so the clock is read more often. */
    private static final int CHUNKS_PER_CHECK = 32;
    private static final String GET_CHUNKS_SRG = "m_140416_";

    private enum Phase { IDLE, ENTITIES, BLOCK_ENTITIES }

    private static volatile Method getChunks;
    private static volatile boolean getChunksLookedUp;

    private SnapshotHistory history = new SnapshotHistory(1);
    private int maxSnapshots = 1;
    private long intervalMillis = 60_000L;
    private volatile List<Snapshot> latest = List.of();
    private final Set<String> mobTypes = new HashSet<>();
    private final Map<Object, String> typeIds = new IdentityHashMap<>();

    private Phase phase = Phase.IDLE;
    private long nextDueMillis;
    private long startedMillis;
    private List<ServerLevel> levels = List.of();
    private int levelIndex;
    /** Slices of the current dimension's entities or chunk holders; null between dimensions. */
    private BudgetedCursor<Entity> entityCursor;
    private BudgetedCursor<ChunkHolder> chunkCursor;
    private String currentDim;
    private Map<String, Integer> entitiesByType;
    private Map<String, Integer> blockEntitiesByMod;
    private Map<ChunkRef, Map<Category, Integer>> perChunk;
    private Map<String, Integer> loadedChunks;
    private boolean failed;
    /** True while the count under way is one for a lag report ({@link #countNow()}). */
    private boolean countingNow;
    private Snapshot fresh;
    /** The only chunks that extra count looks at; null for every chunk. */
    private LoadedChunks onlyThese;
    private Set<ChunkRef> loadedRefs;
    private boolean chunkListRead;

    /** Sets the interval and keeps enough snapshots for the trend window (window / interval + 2). */
    public void configure(int intervalMinutes, int trendWindowMinutes) {
        intervalMillis = intervalMinutes * 60_000L;
        int max = trendWindowMinutes / intervalMinutes + 2;
        if (max != maxSnapshots) {
            SnapshotHistory resized = new SnapshotHistory(max);
            history.all().forEach(resized::add);
            history = resized;
            maxSnapshots = max;
            latest = List.copyOf(history.all());
        }
    }

    /**
     * Starts an extra count for a lag report; the next {@link #step}s do it and {@link #takeFresh()} hands it out. It
     * stays out of the history, so lag checks never push older snapshots out of the trend window. Only chunks that were
     * already loaded at {@code baseline} are counted, so a chunk that merely loaded since then does not look like growth.
     */
    public void countNow(Optional<Snapshot> baseline) {
        abort();
        countingNow = true;
        onlyThese = baseline.flatMap(Snapshot::loaded).orElse(null);
    }

    /** True until the count asked for with {@link #countNow()} is done, or failed. */
    public boolean isCountingNow() {
        return countingNow;
    }

    /** The finished extra count, handed out once; empty when it failed or was dropped. */
    public Optional<Snapshot> takeFresh() {
        Optional<Snapshot> out = Optional.ofNullable(fresh);
        fresh = null;
        return out;
    }

    /** Does this tick's share of the work: stops as soon as about 2 ms are used. */
    public void step(MinecraftServer server, long nowMillis) {
        try {
            if (phase == Phase.IDLE) {
                if (!countingNow && nowMillis < nextDueMillis) {
                    return;
                }
                begin(server, nowMillis);
            }
            long deadline = System.nanoTime() + BUDGET_NANOS;
            while (phase != Phase.IDLE && System.nanoTime() < deadline) {
                if (phase == Phase.ENTITIES) {
                    entitiesStep(deadline);
                } else {
                    blockEntitiesStep(deadline);
                }
            }
            if (phase == Phase.IDLE && entitiesByType != null) {
                finish(nowMillis);
            }
        } catch (RuntimeException e) {
            if (!failed) {
                failed = true;
                ServerMultiTool.LOGGER.warn("Lag Detective could not take a world snapshot ({}); it tries again "
                        + "later and further failures are not logged.", e.getClass().getSimpleName());
            }
            abort();
            nextDueMillis = nowMillis + intervalMillis;
        }
    }

    /** Drops a snapshot in progress. */
    public void abort() {
        phase = Phase.IDLE;
        levels = List.of();
        entityCursor = null;
        chunkCursor = null;
        entitiesByType = null;
        blockEntitiesByMod = null;
        perChunk = null;
        loadedChunks = null;
        countingNow = false;
        fresh = null;
        onlyThese = null;
        loadedRefs = null;
    }

    /** The kept snapshots, oldest first. Safe from any thread (kept for Crash Detective in 0.0.3). */
    public List<Snapshot> latest() {
        return latest;
    }

    /** The history itself; server thread only. */
    public SnapshotHistory history() {
        return history;
    }

    /** True when a snapshot has seen an entity of this type that is a mob. */
    public boolean isMobType(String typeId) {
        return mobTypes.contains(typeId);
    }

    private void begin(MinecraftServer server, long nowMillis) {
        levels = new ArrayList<>();
        server.getAllLevels().forEach(levels::add);
        levelIndex = 0;
        entityCursor = null;
        chunkCursor = null;
        entitiesByType = new HashMap<>();
        blockEntitiesByMod = new HashMap<>();
        perChunk = new HashMap<>();
        loadedChunks = new HashMap<>();
        loadedRefs = new HashSet<>();
        chunkListRead = false;
        startedMillis = nowMillis;
        phase = Phase.ENTITIES;
    }

    /** Opens the next dimension (a reference copy of its entities) or counts a slice of the open one. */
    private void entitiesStep(long deadline) {
        if (entityCursor == null) {
            if (levelIndex >= levels.size()) {
                phase = Phase.BLOCK_ENTITIES;
                levelIndex = 0;
                return;
            }
            ServerLevel level = levels.get(levelIndex++);
            currentDim = level.dimension().location().toString();
            loadedChunks.put(currentDim, level.getChunkSource().getLoadedChunksCount());
            List<Entity> copy = new ArrayList<>();
            level.getAllEntities().forEach(copy::add);
            entityCursor = new BudgetedCursor<>(copy);
            return;
        }
        if (entityCursor.run(this::countEntity, System::nanoTime, deadline)) {
            entityCursor = null;
        }
    }

    /** Opens the next dimension (a reference copy of its chunk holders) or counts a slice of the open one. */
    private void blockEntitiesStep(long deadline) {
        if (chunkCursor == null) {
            if (levelIndex >= levels.size()) {
                phase = Phase.IDLE;
                return;
            }
            ServerLevel level = levels.get(levelIndex++);
            currentDim = level.dimension().location().toString();
            chunkCursor = new BudgetedCursor<>(chunkHolders(level), CHUNKS_PER_CHECK);
            return;
        }
        if (chunkCursor.run(this::countChunk, System::nanoTime, deadline)) {
            chunkCursor = null;
        }
    }

    private void countEntity(Entity e) {
        if (e == null || e.isRemoved() || e instanceof Player) {
            return;
        }
        ChunkRef ref = new ChunkRef(currentDim, e.getBlockX() >> 4, e.getBlockZ() >> 4);
        if (skipped(ref)) {
            return;
        }
        String type = entityTypeId(e.getType());
        entitiesByType.merge(type, 1, Integer::sum);
        Category c;
        if (e instanceof ItemEntity) {
            c = Category.ITEMS;
        } else if (e instanceof ExperienceOrb) {
            c = Category.XP_ORBS;
        } else if (e instanceof Mob) {
            c = Category.MOBS;
            mobTypes.add(type);
        } else {
            c = Category.OTHER_ENTITIES;
        }
        count(ref, c);
    }

    private void countChunk(ChunkHolder holder) {
        LevelChunk chunk = holder.getFullChunk();
        if (chunk == null) {
            return;
        }
        ChunkRef ref = new ChunkRef(currentDim, chunk.getPos().x, chunk.getPos().z);
        chunkListRead = true;
        if (!countingNow) {
            loadedRefs.add(ref); // an extra count is never a baseline itself
        }
        Map<?, BlockEntity> blockEntities = chunk.getBlockEntities();
        if (blockEntities.isEmpty() || skipped(ref)) {
            return;
        }
        for (BlockEntity be : blockEntities.values()) {
            String type = blockEntityTypeId(be.getType());
            int colon = type.indexOf(':');
            blockEntitiesByMod.merge(colon > 0 ? type.substring(0, colon) : type, 1, Integer::sum);
            count(ref, Category.BLOCK_ENTITIES);
        }
    }

    private void finish(long nowMillis) {
        Snapshot s = new Snapshot(nowMillis, entitiesByType, blockEntitiesByMod, perChunk, loadedChunks,
                MemoryProbe.read(), chunkListRead && !countingNow ? Optional.of(new LoadedChunks(loadedRefs))
                : Optional.empty(), 0);
        boolean forReport = countingNow;
        abort();
        if (forReport) {
            fresh = s;
            return;
        }
        history.add(s);
        latest = List.copyOf(history.all());
        nextDueMillis = startedMillis + intervalMillis;
    }

    private boolean skipped(ChunkRef ref) {
        return onlyThese != null && !onlyThese.contains(ref.dimension(), ref.chunkX(), ref.chunkZ());
    }

    private void count(ChunkRef ref, Category c) {
        perChunk.computeIfAbsent(ref, k -> new EnumMap<>(Category.class)).merge(c, 1, Integer::sum);
    }

    private String entityTypeId(EntityType<?> type) {
        String id = typeIds.get(type);
        if (id == null) {
            ResourceLocation key = ForgeRegistries.ENTITY_TYPES.getKey(type);
            id = key == null ? "unknown" : key.toString();
            typeIds.put(type, id);
        }
        return id;
    }

    private String blockEntityTypeId(BlockEntityType<?> type) {
        String id = typeIds.get(type);
        if (id == null) {
            ResourceLocation key = ForgeRegistries.BLOCK_ENTITY_TYPES.getKey(type);
            id = key == null ? "unknown" : key.toString();
            typeIds.put(type, id);
        }
        return id;
    }

    /**
     * A reference copy of a level's chunk holders. Empty when the chunk list can't be read: then one warning, the
     * lookup is given up for good, and snapshots go on without block-entity counts.
     */
    private static List<ChunkHolder> chunkHolders(ServerLevel level) {
        Method m = getChunksMethod();
        if (m == null) {
            return List.of();
        }
        List<ChunkHolder> out = new ArrayList<>();
        try {
            Object holders = m.invoke(level.getChunkSource().chunkMap);
            for (Object o : (Iterable<?>) holders) {
                if (o instanceof ChunkHolder h) {
                    out.add(h);
                }
            }
            return out;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            giveUpChunkList(e);
            return List.of();
        }
    }

    private static Method getChunksMethod() {
        if (!getChunksLookedUp) {
            getChunksLookedUp = true;
            Method m = null;
            try {
                m = ObfuscationReflectionHelper.findMethod(ChunkMap.class, GET_CHUNKS_SRG);
            } catch (RuntimeException | LinkageError e) {
                try {
                    m = ChunkMap.class.getDeclaredMethod("getChunks");
                    m.setAccessible(true);
                } catch (ReflectiveOperationException | RuntimeException | LinkageError e2) {
                    giveUpChunkList(e2);
                    return null;
                }
            }
            getChunks = m;
        }
        return getChunks;
    }

    private static void giveUpChunkList(Throwable e) {
        getChunks = null;
        getChunksLookedUp = true;
        ServerMultiTool.LOGGER.warn("Lag Detective could not read the loaded chunk list ({}); snapshots will not "
                + "count machines.", e.getClass().getSimpleName());
    }
}
