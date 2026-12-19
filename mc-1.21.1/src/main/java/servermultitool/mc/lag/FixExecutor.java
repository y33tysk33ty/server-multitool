package servermultitool.mc.lag;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.OptionalInt;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.OwnableEntity;
import net.minecraft.world.entity.TamableAnimal;
import net.minecraft.world.entity.animal.horse.AbstractHorse;
import net.minecraft.world.entity.boss.enderdragon.EnderDragon;
import net.minecraft.world.entity.boss.wither.WitherBoss;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.AABB;
import net.neoforged.neoforge.common.Tags;
import net.minecraft.core.registries.BuiltInRegistries;
import servermultitool.core.lag.fix.ClearPlan;
import servermultitool.core.lag.fix.CullPlan;
import servermultitool.core.lag.fix.EntityFacts;
import servermultitool.core.lag.fix.FixOutcome;
import servermultitool.core.lag.fix.FixTarget;
import servermultitool.core.lag.fix.ProtectionRules;
import servermultitool.core.lag.fix.TeleportPlan;

/**
 * Does what a fix token stands for. Server thread only. Never loads chunks to look for things: an area that
 * isn't loaded counts as nothing left. Cull and clear touch only the 3x3 chunks around the target chunk.
 */
public final class FixExecutor {
    public static final String DONE = "lag.fix.done";
    public static final String FROZEN = "lag.fix.frozen";
    public static final String CULLED = "lag.fix.culled";
    public static final String NOTHING_LEFT = "lag.fix.nothingLeft";
    public static final String PLAYERS_ONLY = "lag.fix.playersOnly";
    public static final String NO_SAFE_SPOT = "lag.fix.noSafeSpot";

    private final MinecraftServer server;
    private final int cullLeave;
    private final ProtectionRules rules;

    public FixExecutor(MinecraftServer server, int cullLeave, ProtectionRules rules) {
        this.server = server;
        this.cullLeave = cullLeave;
        this.rules = rules;
    }

    /** {@code player} is who clicked, or null for the console. */
    public FixOutcome execute(FixTarget target, ServerPlayer player) {
        ServerLevel level = level(target.dimension());
        if (level == null) {
            return nothing();
        }
        int cx = target.x() >> 4;
        int cz = target.z() >> 4;
        return switch (target.kind()) {
            case TELEPORT -> teleport(level, target, player);
            case CLEAR_ITEMS -> loaded(level, cx, cz) ? clearItems(level, cx, cz) : nothing();
            case CULL_MOBS -> loaded(level, cx, cz) ? cull(level, cx, cz, target.what()) : nothing();
            case FREEZE_CHUNK -> {
                if (!loaded(level, cx, cz)) {
                    yield nothing();
                }
                String id = TickProbe.freezes.freezeChunk(target.dimension(), cx, cz);
                TickProbe.refreshFrozen();
                yield new FixOutcome(true, 1, FROZEN, id);
            }
            case FREEZE_BLOCK_ENTITY -> {
                BlockPos pos = new BlockPos(target.x(), target.y(), target.z());
                if (!loaded(level, cx, cz)) {
                    yield nothing();
                }
                BlockEntity be = level.getBlockEntity(pos);
                ResourceLocation beKey = be == null ? null : BuiltInRegistries.BLOCK_ENTITY_TYPE.getKey(be.getType());
                if (beKey == null || !beKey.toString().equals(target.what())) {
                    yield nothing();
                }
                String id = TickProbe.freezes.freezeBlockEntity(target.dimension(), target.x(), target.y(),
                        target.z(), target.what());
                TickProbe.refreshFrozen();
                yield new FixOutcome(true, 1, FROZEN, id);
            }
        };
    }

    private static FixOutcome nothing() {
        return new FixOutcome(false, 0, NOTHING_LEFT);
    }

    private ServerLevel level(String dimension) {
        for (ServerLevel l : server.getAllLevels()) {
            if (l.dimension().location().toString().equals(dimension)) {
                return l;
            }
        }
        return null;
    }

    private static boolean loaded(ServerLevel level, int cx, int cz) {
        return level.getChunkSource().getChunkNow(cx, cz) != null;
    }

    /** The 3x3 chunks around the target chunk, over the full build height. */
    private static AABB area(ServerLevel level, int cx, int cz) {
        return new AABB((cx - 1) * 16, level.getMinBuildHeight(), (cz - 1) * 16, (cx + 2) * 16,
                level.getMaxBuildHeight(), (cz + 2) * 16);
    }

    private FixOutcome clearItems(ServerLevel level, int cx, int cz) {
        List<Entity> found = level.getEntities((Entity) null, area(level, cx, cz),
                e -> e.getType() == EntityType.ITEM || e.getType() == EntityType.EXPERIENCE_ORB);
        List<CullPlan.Candidate> candidates = new ArrayList<>();
        for (Entity e : found) {
            candidates.add(new CullPlan.Candidate(e.getId(), facts(e)));
        }
        Set<Integer> chosen = new HashSet<>(ClearPlan.choose(candidates, rules));
        int n = 0;
        for (Entity e : found) {
            if (chosen.contains(e.getId())) {
                e.discard();
                n++;
            }
        }
        return n == 0 ? nothing() : new FixOutcome(true, n, DONE);
    }

    private FixOutcome cull(ServerLevel level, int cx, int cz, String typeId) {
        ResourceLocation key = ResourceLocation.tryParse(typeId);
        if (key == null || !BuiltInRegistries.ENTITY_TYPE.containsKey(key)) {
            return nothing();
        }
        EntityType<?> type = BuiltInRegistries.ENTITY_TYPE.get(key);
        List<? extends Entity> found = level.getEntities(type, area(level, cx, cz), e -> true);
        List<CullPlan.Candidate> candidates = new ArrayList<>();
        for (Entity e : found) {
            candidates.add(new CullPlan.Candidate(e.getId(), facts(e)));
        }
        Set<Integer> chosen = new HashSet<>(CullPlan.choose(candidates, rules, cullLeave, typeId));
        int n = 0;
        for (Entity e : found) {
            // re-checked right here, so a protected entity is never removed even if the plan went wrong
            if (chosen.contains(e.getId()) && !rules.isProtected(facts(e))) {
                e.discard();
                n++;
            }
        }
        if (n == 0) {
            return nothing();
        }
        int left = found.size() - n;
        return left == 0 ? new FixOutcome(true, n, DONE) : new FixOutcome(true, n, CULLED, String.valueOf(left));
    }

    private FixOutcome teleport(ServerLevel level, FixTarget t, ServerPlayer player) {
        if (player == null) {
            return new FixOutcome(false, 0, PLAYERS_ONLY);
        }
        // like vanilla /tp, this may load the target chunk
        level.getChunk(t.x() >> 4, t.z() >> 4);
        int surfaceY = level.getHeight(Heightmap.Types.MOTION_BLOCKING, t.x(), t.z());
        boolean surfaceSafe = !level.dimensionType().hasCeiling() && canStand(level, t.x(), surfaceY, t.z());
        OptionalInt y = TeleportPlan.pickY(t.y(), canStand(level, t.x(), t.y(), t.z()), surfaceY, surfaceSafe,
                level.getMinBuildHeight());
        if (y.isEmpty()) {
            return new FixOutcome(false, 0, NO_SAFE_SPOT);
        }
        player.teleportTo(level, t.x() + 0.5, y.getAsInt(), t.z() + 0.5, player.getYRot(), player.getXRot());
        return new FixOutcome(true, 1, DONE);
    }

    /** Room for a player at (x, y): two free blocks, solid dry ground below, no fire or lava. */
    private static boolean canStand(ServerLevel level, int x, int y, int z) {
        BlockPos feet = new BlockPos(x, y, z);
        BlockPos below = feet.below();
        if (y - 1 < level.getMinBuildHeight() || y + 1 >= level.getMaxBuildHeight()) {
            return false;
        }
        for (BlockPos p : new BlockPos[] {feet, feet.above()}) {
            BlockState s = level.getBlockState(p);
            if (!s.getCollisionShape(level, p).isEmpty() || !s.getFluidState().isEmpty() || s.is(BlockTags.FIRE)) {
                return false;
            }
        }
        BlockState ground = level.getBlockState(below);
        return !ground.getCollisionShape(level, below).isEmpty() && !ground.getFluidState().is(FluidTags.LAVA)
                && !ground.is(BlockTags.FIRE);
    }

    /** What the protection rules need to know about a live entity. */
    static EntityFacts facts(Entity e) {
        EntityType<?> type = e.getType();
        ResourceLocation id = BuiltInRegistries.ENTITY_TYPE.getKey(type);
        Set<String> tags = new HashSet<>();
        type.builtInRegistryHolder().tags().forEach(k -> tags.add("#" + k.location()));
        boolean tamed = e instanceof OwnableEntity o && o.getOwnerUUID() != null
                || e instanceof TamableAnimal ta && ta.isTame()
                || e instanceof AbstractHorse h && h.isTamed();
        boolean leashed = e instanceof Mob m && m.isLeashed();
        boolean boss = type.is(Tags.EntityTypes.BOSSES) || e instanceof EnderDragon || e instanceof WitherBoss;
        return new EntityFacts(id == null ? "" : id.toString(), tags, e instanceof Player, e.hasCustomName(), tamed,
                leashed, e.isVehicle() || e.isPassenger(), boss);
    }
}
