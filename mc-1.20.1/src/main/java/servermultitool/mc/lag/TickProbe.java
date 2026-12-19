package servermultitool.mc.lag;

import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.server.ServerStartedEvent;
import net.minecraftforge.event.server.ServerStoppingEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.registries.ForgeRegistries;
import servermultitool.ServerMultiTool;
import servermultitool.core.lag.Subject;
import servermultitool.core.lag.TickTimings;
import servermultitool.core.lag.fix.FreezeRegistry;

/**
 * The switchboard the tick-loop mixins call. Idle cost: the hooks read {@link #anyFrozen} and {@link #active} and do
 * nothing else. Measuring runs only between {@link #begin} and {@link #end}, on the server thread. Every method the
 * hooks call catches its own failures, logs them once per site and never lets them reach the game.
 */
public final class TickProbe {
    /** True while an investigation measures; written and read on the server thread only. */
    public static boolean active;
    /** The timings being filled while {@link #active}; null otherwise. */
    public static TickTimings timings;
    public static final FreezeRegistry freezes = new FreezeRegistry();
    /** Mirrors {@code freezes.anyFrozen()}; refresh with {@link #refreshFrozen()} after changing the registry. */
    public static volatile boolean anyFrozen;
    /** True while a Forge tick event is being posted during an investigation; read by the stack sampler. */
    public static volatile boolean inTickEvent;
    /**
     * Counts tick-event boundaries: odd while inside an event, even outside. A sampler that reads the same odd value
     * before and after capturing a stack knows the capture happened inside one event.
     */
    public static volatile long eventSeq;
    /**
     * Whole-tick timer ({@code MinecraftServer#tickServer} HEAD to RETURN), always on: two clock reads per tick.
     * Server thread only. {@link #fullTickHooked} stays false when the hook did not install.
     */
    public static boolean fullTickHooked;
    private static long fullTickStart;
    /** The last finished tick's whole time in ns; 0 before the first one. */
    public static long lastFullTickNanos;
    /**
     * {@link System#nanoTime()} when the last whole tick finished; 0 before the first one. Volatile, so the crash
     * and freeze watchers on other threads can read it; one volatile write per tick.
     */
    public static volatile long lastFullTickEndNanos;

    /**
     * Kinds whose hook has reported in some investigation since start-up. A hook only fires for something that ticks,
     * so this is how a later run tells "nothing of that kind was ticking" from "the hook never works". Costs nothing
     * while idle: it is only updated when a run ends. Server thread only.
     */
    private static final Set<Subject.Kind> HOOKS_SEEN = java.util.EnumSet.noneOf(Subject.Kind.class);

    private static long blockEntityStart;
    private static long entityStart;
    private static long tickEventStart;
    private static final Map<Object, String[]> TYPE_IDS = new IdentityHashMap<>();
    private static final Map<ResourceKey<Level>, String> DIMENSIONS = new IdentityHashMap<>();
    /*
     * Per-investigation caches from a ticking thing to its accumulator, so a timed tick does one identity lookup and
     * a long add instead of building a Subject, hashing it and looking it up every tick. Cleared at begin and end.
     * Server thread only: plain IdentityHashMaps, never touched by the sampler or any other thread.
     */
    private static final int CACHE_START_SIZE = 4096;
    private static final Map<BlockEntity, long[]> BLOCK_ENTITY_SLOTS = new IdentityHashMap<>(CACHE_START_SIZE);
    private static final Map<Entity, EntitySlot> ENTITY_SLOTS = new IdentityHashMap<>(CACHE_START_SIZE);

    /** An entity's accumulator for the block and level it was last timed in. */
    private static final class EntitySlot {
        long pos;
        Level level;
        long[] slot;
    }
    private static final Set<String> FAILED_SITES = ConcurrentHashMap.newKeySet();

    private TickProbe() {
    }

    /** Starts measuring into {@code t}. Server thread only. */
    public static void begin(TickTimings t) {
        try {
            blockEntityStart = 0;
            entityStart = 0;
            tickEventStart = 0;
            BLOCK_ENTITY_SLOTS.clear();
            ENTITY_SLOTS.clear();
            if (t != null) {
                t.setHooksKnownWorking(HOOKS_SEEN);
            }
            timings = t;
            active = t != null;
        } catch (RuntimeException e) {
            failed("begin", e);
        }
    }

    /** Stops measuring and returns what was measured (null if nothing was running). Server thread only. */
    public static TickTimings end() {
        try {
            active = false;
            inTickEvent = false;
            if ((eventSeq & 1) == 1) {
                eventSeq++;
            }
            TickTimings t = timings;
            timings = null;
            if (t != null) {
                HOOKS_SEEN.addAll(t.seenKinds());
            }
            BLOCK_ENTITY_SLOTS.clear();
            ENTITY_SLOTS.clear();
            return t;
        } catch (RuntimeException e) {
            failed("end", e);
            return null;
        }
    }

    public static void refreshFrozen() {
        try {
            anyFrozen = freezes.anyFrozen();
        } catch (RuntimeException e) {
            failed("refreshFrozen", e);
        }
    }

    // ---- block entities (LevelChunk$BoundTickingBlockEntity#tick) ----

    /** Lock-free and allocation-free: one read of the frozen-set copy, then binary searches only in that dimension. */
    public static boolean isFrozen(BlockEntity be) {
        try {
            Level level = be.getLevel();
            if (level == null) {
                return false;
            }
            FreezeRegistry.DimensionFreezes f = freezes.frozenIn(dimension(level));
            if (f == null) {
                return false;
            }
            BlockPos p = be.getBlockPos();
            return f.isChunkFrozen(FreezeRegistry.chunkKey(p.getX() >> 4, p.getZ() >> 4))
                    || f.isBlockEntityFrozen(FreezeRegistry.blockPosKey(p.getX(), p.getY(), p.getZ()));
        } catch (RuntimeException e) {
            failed("blockEntityFrozen", e);
            return false;
        }
    }

    public static void blockEntityStart() {
        blockEntityStart = System.nanoTime();
    }

    public static void blockEntityEnd(BlockEntity be) {
        try {
            long nanos = System.nanoTime() - blockEntityStart;
            long start = blockEntityStart;
            blockEntityStart = 0;
            TickTimings t = timings;
            if (start == 0 || t == null) {
                return;
            }
            long[] slot = BLOCK_ENTITY_SLOTS.get(be);
            if (slot == null) {
                Level level = be.getLevel();
                if (level == null) {
                    return;
                }
                // a block entity never moves: its subject is built and looked up once per investigation
                String[] id = blockEntityTypeId(be.getType());
                BlockPos p = be.getBlockPos();
                slot = t.slot(new Subject(Subject.Kind.BLOCK_ENTITY, id[0], id[1], dimension(level),
                        p.getX(), p.getY(), p.getZ()));
                BLOCK_ENTITY_SLOTS.put(be, slot);
            }
            slot[0] += nanos;
        } catch (RuntimeException e) {
            failed("blockEntityEnd", e);
        }
    }

    // ---- entities (ServerLevel#tickNonPassenger; passengers count inside their vehicle) ----

    /**
     * Players are never frozen: a freeze skips the ticking of things, not of people. Neither is a vehicle carrying a
     * player, since skipping the vehicle's tick skips its riders' too and the player could not get off.
     */
    public static boolean isFrozen(Level level, Entity e) {
        try {
            if (e instanceof Player) {
                return false;
            }
            FreezeRegistry.DimensionFreezes f = freezes.frozenIn(dimension(level));
            if (f == null) {
                return false;
            }
            BlockPos p = e.blockPosition();
            return f.isChunkFrozen(FreezeRegistry.chunkKey(p.getX() >> 4, p.getZ() >> 4)) && !carriesPlayer(e);
        } catch (RuntimeException ex) {
            failed("entityFrozen", ex);
            return false;
        }
    }

    /** True when a player rides {@code e}, directly or on another passenger. Only asked inside a frozen chunk. */
    private static boolean carriesPlayer(Entity e) {
        if (!e.isVehicle()) {
            return false;
        }
        for (Entity rider : e.getIndirectPassengers()) {
            if (rider instanceof Player) {
                return true;
            }
        }
        return false;
    }

    public static void entityStart() {
        entityStart = System.nanoTime();
    }

    public static void entityEnd(Level level, Entity e) {
        try {
            long nanos = System.nanoTime() - entityStart;
            long start = entityStart;
            entityStart = 0;
            TickTimings t = timings;
            if (start == 0 || t == null) {
                return;
            }
            BlockPos p = e.blockPosition();
            long pos = p.asLong();
            EntitySlot es = ENTITY_SLOTS.get(e);
            if (es == null || es.pos != pos || es.level != level) {
                // first time, or it moved to another block: same subject as before (type, level, block position)
                String[] id = entityTypeId(e.getType());
                long[] slot = t.slot(new Subject(Subject.Kind.ENTITY, id[0], id[1], dimension(level),
                        p.getX(), p.getY(), p.getZ()));
                if (es == null) {
                    es = new EntitySlot();
                    ENTITY_SLOTS.put(e, es);
                }
                es.pos = pos;
                es.level = level;
                es.slot = slot;
            }
            es.slot[0] += nanos;
        } catch (RuntimeException ex) {
            failed("entityEnd", ex);
        }
    }

    // ---- the whole tick (MinecraftServer#tickServer HEAD / RETURN) ----

    public static void fullTickStart() {
        fullTickHooked = true;
        fullTickStart = System.nanoTime();
    }

    public static void fullTickEnd() {
        long end = System.nanoTime();
        long start = fullTickStart;
        if (start != 0) {
            lastFullTickNanos = end - start;
        }
        lastFullTickEndNanos = end;
    }

    // ---- Forge tick events (MinecraftServer#tickServer / #tickChildren) ----

    public static void tickEventStart() {
        tickEventStart = System.nanoTime();
        if ((eventSeq & 1) == 0) {
            eventSeq++;
        }
        inTickEvent = true;
    }

    public static void tickEventEnd() {
        try {
            inTickEvent = false;
            if ((eventSeq & 1) == 1) {
                eventSeq++;
            }
            long start = tickEventStart;
            tickEventStart = 0;
            TickTimings t = timings;
            if (start != 0 && t != null) {
                t.addTickEventNanos(System.nanoTime() - start);
            }
        } catch (RuntimeException e) {
            failed("tickEventEnd", e);
        }
    }

    // ---- helpers ----

    /** {type id, mod id} of a block entity type, cached. */
    private static String[] blockEntityTypeId(BlockEntityType<?> type) {
        String[] id = TYPE_IDS.get(type);
        if (id == null) {
            id = idOf(ForgeRegistries.BLOCK_ENTITY_TYPES.getKey(type));
            TYPE_IDS.put(type, id);
        }
        return id;
    }

    /** {type id, mod id} of an entity type, cached. */
    private static String[] entityTypeId(EntityType<?> type) {
        String[] id = TYPE_IDS.get(type);
        if (id == null) {
            id = idOf(ForgeRegistries.ENTITY_TYPES.getKey(type));
            TYPE_IDS.put(type, id);
        }
        return id;
    }

    private static String[] idOf(ResourceLocation key) {
        return key == null ? new String[] {"unknown", "unknown"} : new String[] {key.toString(), key.getNamespace()};
    }

    private static String dimension(Level level) {
        ResourceKey<Level> key = level.dimension();
        String dim = DIMENSIONS.get(key);
        if (dim == null) {
            dim = key.location().toString();
            DIMENSIONS.put(key, dim);
        }
        return dim;
    }

    private static void failed(String site, Throwable e) {
        if (FAILED_SITES.add(site)) {
            ServerMultiTool.LOGGER.warn("Lag Detective tick hook '{}' failed ({}); the game goes on unaffected "
                    + "and further failures here are not logged.",site, e.getClass().getSimpleName(), e);
        }
    }

    /**
     * Test-only check for the real-server runs, switched on by {@code -Dservermultitool.probeSelfTest=true}:
     * measures for 10 s after the server started and logs one line. Does nothing without the property.
     */
    public static final class SelfTest {
        public static final String PROPERTY = "servermultitool.probeSelfTest";
        private static final long DURATION_NANOS = 10_000_000_000L;
        private boolean pending;
        private long startedAt;

        @SubscribeEvent
        public void onStarted(ServerStartedEvent event) {
            pending = true;
        }

        @SubscribeEvent
        public void onTick(TickEvent.ServerTickEvent event) {
            if (event.phase != TickEvent.Phase.END) {
                return;
            }
            try {
                if (pending) {
                    pending = false;
                    startedAt = System.nanoTime();
                    begin(new TickTimings());
                } else if (startedAt != 0 && System.nanoTime() - startedAt >= DURATION_NANOS) {
                    startedAt = 0;
                    report(end());
                }
            } catch (RuntimeException e) {
                failed("selfTest", e);
            }
        }

        @SubscribeEvent
        public void onStopping(ServerStoppingEvent event) {
            pending = false;
            startedAt = 0;
            end();
        }

        private static void report(TickTimings t) {
            if (t == null) {
                return;
            }
            long blockEntities = t.totals().keySet().stream()
                    .filter(s -> s.kind() == Subject.Kind.BLOCK_ENTITY).count();
            long entities = t.totals().keySet().stream().filter(s -> s.kind() == Subject.Kind.ENTITY).count();
            ServerMultiTool.LOGGER.info("probe self-test: blockEntities={} entities={} tickEvents={} unseen={}",
                    blockEntities, entities, String.format(java.util.Locale.ROOT, "%.1f",
                            t.tickEventNanos() / 1_000_000.0), t.unseenKinds());
        }
    }
}
