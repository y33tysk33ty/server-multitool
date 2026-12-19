package servermultitool.mc.blocklog;

import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.arguments.blocks.BlockStateParser;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.OwnableEntity;
import net.minecraft.world.entity.item.PrimedTnt;
import net.minecraft.world.entity.monster.Creeper;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.ItemSupplier;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.BucketItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Explosion;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.BaseFireBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.LiquidBlockContainer;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.neoforged.neoforge.common.util.BlockSnapshot;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.event.CommandEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.event.level.ExplosionEvent;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.minecraft.core.registries.BuiltInRegistries;
import servermultitool.ServerMultiTool;
import servermultitool.core.blocklog.Action;
import servermultitool.core.blocklog.Actor;
import servermultitool.core.blocklog.BlockLogRecord;
import servermultitool.core.blocklog.BlockLogSettings;
import servermultitool.core.blocklog.BlockLogWriter;
import servermultitool.core.blocklog.ExplosionActor;
import servermultitool.core.blocklog.PayloadRule;
import servermultitool.core.blocklog.PlaceRule;

/**
 * Turns NeoForge events into Block Log records on the server thread and hands them to the writer. Every
 * handler runs at LOWEST priority (so it sees the final outcome), skips cancelled events and ignored
 * worlds, and never throws into the game.
 *
 * <p>Buckets: NeoForge reports no placement for them, so the right-click that uses one notes the one block the
 * bucket acts on (picked the same way the bucket picks it), and the next server tick phase compares it with what is
 * there now. Fire from flint and steel or a fire charge arrives as a normal placement.
 *
 * <p>For rollback, a place keeps the block it replaced ({@code extra}), and a broken or blown-up block that has a
 * block entity keeps that entity's saved data, captured before it is removed ({@code payload}); the writer
 * decides later whether to keep it. Plain blocks cost nothing extra.
 *
 * <p>While a rollback batch changes the world, {@code module.recording()} is false, so the rollback's own
 * changes are not recorded as places, breaks or explosions (it saves its own summary record instead).
 */
public final class BlockLogListener {
    private static final int MAX_PENDING_BUCKETS = 256;

    private final BlockLogModule module;
    private final Clock clock;
    private final Set<String> warned = ConcurrentHashMap.newKeySet();
    /** Blocks a bucket was just used on; server thread only. */
    private final List<PendingBucket> pendingBuckets = new ArrayList<>();

    private record PendingBucket(ServerLevel level, BlockPos pos, BlockState before, Actor actor, boolean scoop) {}

    BlockLogListener(BlockLogModule module, Clock clock) {
        this.module = module;
        this.clock = clock;
    }

    // ---- blocks ----

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public void onBreak(BlockEvent.BreakEvent e) {
        try {
            if (e.isCanceled() || !module.recording() || !module.settings().logBlocks()) {
                return;
            }
            BlockState state = e.getState();
            Player player = e.getPlayer();
            String world = world(e.getLevel());
            if (player == null || world == null || state.isAir() || ignored(world)) {
                return;
            }
            byte[] contents = contents(e.getLevel(), e.getPos(), state, "break contents");
            offer(block(world, e.getPos(), actor(player), Action.BREAK, state, "", contents,
                    PayloadRule.IF_NOT_OWNER));
        } catch (Throwable t) {
            warn("break", t);
        }
    }

    /** Also receives {@link BlockEvent.EntityMultiPlaceEvent} (beds, doors): every block is recorded. */
    @SubscribeEvent(priority = EventPriority.LOWEST)
    public void onPlace(BlockEvent.EntityPlaceEvent e) {
        try {
            if (e.isCanceled() || !module.recording() || !module.settings().logBlocks()) {
                return;
            }
            if (!(e.getEntity() instanceof Player player)) {
                return; // endermen, snow golems and other mobs are not recorded
            }
            String world = world(e.getLevel());
            if (world == null || ignored(world)) {
                return;
            }
            Actor actor = actor(player);
            List<BlockLogRecord> records = new ArrayList<>();
            if (e instanceof BlockEvent.EntityMultiPlaceEvent multi) {
                for (BlockSnapshot snap : multi.getReplacedBlockSnapshots()) {
                    BlockState placed = e.getLevel().getBlockState(snap.getPos());
                    addPlace(records, world, snap.getPos(), actor, player, snap.getState(), placed);
                }
            } else {
                addPlace(records, world, e.getPos(), actor, player, e.getBlockSnapshot().getState(),
                        e.getPlacedBlock());
            }
            offerAll(records);
        } catch (Throwable t) {
            warn("place", t);
        }
    }

    private void addPlace(List<BlockLogRecord> out, String world, BlockPos pos, Actor actor, Player player,
            BlockState replaced, BlockState placed) {
        if (placed.isAir()) {
            return;
        }
        boolean fire = placed.getBlock() instanceof BaseFireBlock && !(replaced.getBlock() instanceof BaseFireBlock);
        if (PlaceRule.isRecordedPlace(fire, holdsItemFor(player, placed.getBlock()))) {
            out.add(block(world, pos, actor, Action.PLACE, placed, BlockStateParser.serialize(replaced), null,
                    PayloadRule.NONE));
        }
    }

    private static boolean holdsItemFor(Player player, Block block) {
        return placesBlock(player.getMainHandItem(), block) || placesBlock(player.getOffhandItem(), block);
    }

    /**
     * True when the stack is the item that places this block: its own block (seeds, redstone, string, door
     * and bed halves) or a variant registered to it (a torch placed on a wall).
     */
    private static boolean placesBlock(ItemStack stack, Block block) {
        return stack.getItem() instanceof BlockItem item
                && (item.getBlock() == block || block.asItem() == item);
    }

    // ---- buckets ----

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public void onBucket(PlayerInteractEvent.RightClickItem e) {
        try {
            if (e.isCanceled() || !module.recording() || !module.settings().logBlocks()) {
                return;
            }
            if (!(e.getItemStack().getItem() instanceof BucketItem bucket)) {
                return; // modded fluid containers: where they act is unknown
            }
            if (!(e.getLevel() instanceof ServerLevel level) || ignored(world(level))
                    || pendingBuckets.size() >= MAX_PENDING_BUCKETS) {
                return;
            }
            Fluid content = bucket.content;
            boolean scoop = content == Fluids.EMPTY;
            BlockHitResult hit = Item.getPlayerPOVHitResult(level, e.getEntity(),
                    scoop ? ClipContext.Fluid.SOURCE_ONLY : ClipContext.Fluid.NONE);
            if (hit.getType() != HitResult.Type.BLOCK) {
                return;
            }
            BlockPos clicked = hit.getBlockPos();
            BlockState clickedState = level.getBlockState(clicked);
            // the same choice BucketItem makes: into the clicked block if it can hold the fluid, else in front
            BlockPos target = scoop || (clickedState.getBlock() instanceof LiquidBlockContainer holder
                    && holder.canPlaceLiquid(e.getEntity(), level, clicked, clickedState, content))
                    ? clicked
                    : clicked.relative(hit.getDirection());
            pendingBuckets.add(new PendingBucket(level, target, level.getBlockState(target), actor(e.getEntity()),
                    scoop));
        } catch (Throwable t) {
            warn("bucket", t);
        }
    }

    /** Bucket use finishes right after its event, so any later tick phase sees the result. */
    @SubscribeEvent
    public void onTickStart(ServerTickEvent.Pre e) {
        checkBuckets();
    }

    @SubscribeEvent
    public void onTickEnd(ServerTickEvent.Post e) {
        checkBuckets();
    }

    private void checkBuckets() {
        if (pendingBuckets.isEmpty()) {
            return;
        }
        try {
            List<PendingBucket> due = new ArrayList<>(pendingBuckets);
            pendingBuckets.clear();
            if (!module.recording()) {
                return;
            }
            List<BlockLogRecord> records = new ArrayList<>();
            for (PendingBucket p : due) {
                BlockState now = p.level().getBlockState(p.pos());
                if (now.equals(p.before())) {
                    continue;
                }
                FluidState oldFluidState = p.before().getFluidState();
                FluidState newFluidState = now.getFluidState();
                BlockState oldFluid = fluidBlock(oldFluidState);
                BlockState newFluid = fluidBlock(newFluidState);
                String world = world(p.level());
                switch (PlaceRule.bucketChange(p.scoop(), fluidId(oldFluid), oldFluidState.isSource(),
                        fluidId(newFluid), newFluidState.isSource(), p.before().isAir(), now.isAir())) {
                    // the replaced block is what was there before the bucket: air, a flowing fluid, or the
                    // block before it was waterlogged
                    case PLACE_FLUID -> records.add(block(world, p.pos(), p.actor(), Action.PLACE, newFluid,
                            BlockStateParser.serialize(p.before()), null, PayloadRule.NONE));
                    case BREAK_FLUID -> records.add(block(world, p.pos(), p.actor(), Action.BREAK, oldFluid));
                    case BREAK_BLOCK -> records.add(block(world, p.pos(), p.actor(), Action.BREAK, p.before()));
                    case NONE -> { }
                }
            }
            offerAll(records);
        } catch (Throwable t) {
            warn("bucket check", t);
        }
    }

    private static BlockState fluidBlock(FluidState fluid) {
        return fluid.isEmpty() ? null : fluid.createLegacyBlock();
    }

    private static String fluidId(BlockState fluidBlock) {
        return fluidBlock == null ? "" : blockId(fluidBlock);
    }

    // ---- explosions ----

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public void onExplosion(ExplosionEvent.Detonate e) {
        try {
            if (!module.recording() || !module.settings().logExplosions()) {
                return;
            }
            Level level = e.getLevel();
            Explosion explosion = e.getExplosion();
            if (level.isClientSide() || !explosion.interactsWithBlocks()
                    || explosion.getBlockInteraction() == Explosion.BlockInteraction.TRIGGER_BLOCK
                    || e.getAffectedBlocks().isEmpty()) {
                return; // e.g. a creeper with mob griefing off, or a wind charge (it only flips levers and doors)
            }
            String world = world(level);
            if (ignored(world)) {
                return;
            }
            Actor actor = explosionActor(explosion);
            long now = clock.millis();
            List<BlockLogRecord> records = new ArrayList<>();
            // Detonate fires before any block is removed, so block entities are still there to save
            for (BlockPos pos : e.getAffectedBlocks()) {
                BlockState state = level.getBlockState(pos);
                if (!state.isAir()) {
                    byte[] contents = contents(level, pos, state, "explosion contents");
                    records.add(new BlockLogRecord(now, world, pos.getX(), pos.getY(), pos.getZ(), actor,
                            Action.EXPLOSION, blockId(state), 1, BlockStateParser.serialize(state), "", contents,
                            contents == null ? PayloadRule.NONE : PayloadRule.ALWAYS, 0));
                }
            }
            offerAll(records);
        } catch (Throwable t) {
            warn("explosion", t);
        }
    }

    private static Actor explosionActor(Explosion explosion) {
        Entity exploder = explosion.getDirectSourceEntity();
        String typeId = exploder == null ? null : entityId(exploder);
        if (exploder instanceof PrimedTnt tnt) {
            return ExplosionActor.choose(ExplosionActor.Kind.TNT, culprit(tnt.getOwner()), typeId);
        }
        if (exploder instanceof Creeper creeper) {
            return ExplosionActor.choose(ExplosionActor.Kind.CREEPER, culprit(creeper.getTarget()), typeId);
        }
        return ExplosionActor.choose(ExplosionActor.Kind.OTHER, culprit(explosion.getIndirectSourceEntity()), typeId);
    }

    private static Optional<ExplosionActor.Culprit> culprit(Entity entity) {
        if (!(entity instanceof Player p)) {
            return Optional.empty();
        }
        String name = name(p);
        return Optional.of(p instanceof FakePlayer
                ? ExplosionActor.Culprit.fakePlayer(name)
                : ExplosionActor.Culprit.player(p.getUUID(), name));
    }

    // ---- kills and deaths ----

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public void onDeath(LivingDeathEvent e) {
        try {
            if (e.isCanceled() || !module.recording() || !module.settings().logKills()) {
                return;
            }
            LivingEntity victim = e.getEntity();
            Level level = victim.level();
            if (level.isClientSide()) {
                return;
            }
            String world = world(level);
            if (ignored(world)) {
                return;
            }
            DamageSource source = e.getSource();
            Entity killer = source.getEntity();
            BlockPos pos = victim.blockPosition();
            long now = clock.millis();
            List<BlockLogRecord> records = new ArrayList<>();
            boolean victimIsPlayer = victim instanceof Player;
            if (victim instanceof Player died && !(died instanceof FakePlayer)) {
                // a machine's fake player is stored as #name, like the actor of its own records
                String cause = killer instanceof FakePlayer fp ? actor(fp).key()
                        : killer instanceof Player kp ? name(kp)
                        : killer != null ? entityId(killer) : damageTypeId(source);
                records.add(new BlockLogRecord(now, world, pos.getX(), pos.getY(), pos.getZ(), actor(died),
                        Action.DEATH, cause, 1, ""));
            }
            if (killer instanceof Player kp && killer != victim && !(victim instanceof FakePlayer)) {
                String typeId = entityId(victim);
                boolean tamedOrOwned = victim instanceof OwnableEntity owned && owned.getOwnerUUID() != null;
                if (module.killPolicy().recordKill(typeId, entityTags(victim), victimIsPlayer, victim.hasCustomName(),
                        tamedOrOwned, victim instanceof Villager)) {
                    String target = victim instanceof Player vp ? name(vp) : typeId;
                    records.add(new BlockLogRecord(now, world, pos.getX(), pos.getY(), pos.getZ(), actor(kp),
                            Action.KILL, target, 1, weaponId(kp, source.getDirectEntity())));
                }
            }
            offerAll(records);
        } catch (Throwable t) {
            warn("death", t);
        }
    }

    /**
     * The item that did the killing: the killer's main hand for a direct hit, the thrown item for snowballs,
     * potions and the like; "" for other projectiles (arrows, tridents), where it is not known.
     */
    private static String weaponId(Player killer, Entity direct) {
        ItemStack weapon;
        if (direct == null || direct == killer) {
            weapon = killer.getMainHandItem();
        } else if (direct instanceof ItemSupplier thrown) {
            weapon = thrown.getItem();
        } else {
            return "";
        }
        return weapon.isEmpty() ? "" : id(BuiltInRegistries.ITEM.getKey(weapon.getItem()));
    }

    private static Set<String> entityTags(Entity entity) {
        return entity.getType().getTags()
                .map(tag -> tag.location().toString())
                .collect(Collectors.toSet());
    }

    private static String damageTypeId(DamageSource source) {
        return source.typeHolder().unwrapKey().map(k -> k.location().toString()).orElse(source.getMsgId());
    }

    // ---- commands ----

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public void onCommand(CommandEvent e) {
        try {
            if (e.isCanceled() || !module.recording() || !module.settings().logCommands()) {
                return;
            }
            CommandSourceStack source = e.getParseResults().getContext().getSource();
            if (!(source.getEntity() instanceof ServerPlayer player) || player instanceof FakePlayer) {
                return; // console, command blocks, mobs and machines are not recorded
            }
            String raw = e.getParseResults().getReader().getString().strip();
            String name = commandName(raw);
            String world = world(player.level());
            if (name.isEmpty() || ignored(world)) {
                return;
            }
            BlockPos pos = player.blockPosition();
            offer(new BlockLogRecord(clock.millis(), world, pos.getX(), pos.getY(), pos.getZ(), actor(player),
                    Action.COMMAND, name, 1, module.privacy().trim(raw)));
        } catch (Throwable t) {
            warn("command", t);
        }
    }

    private static String commandName(String raw) {
        String cmd = raw.startsWith("/") ? raw.substring(1).strip() : raw;
        int space = 0;
        while (space < cmd.length() && !Character.isWhitespace(cmd.charAt(space))) {
            space++;
        }
        return cmd.substring(0, space);
    }

    // ---- shared ----

    private BlockLogRecord block(String world, BlockPos pos, Actor actor, Action action, BlockState state) {
        return block(world, pos, actor, action, state, "", null, PayloadRule.NONE);
    }

    private BlockLogRecord block(String world, BlockPos pos, Actor actor, Action action, BlockState state,
            String replaced, byte[] payload, PayloadRule rule) {
        return new BlockLogRecord(clock.millis(), world, pos.getX(), pos.getY(), pos.getZ(), actor, action,
                blockId(state), 1, BlockStateParser.serialize(state), replaced, payload,
                payload == null ? PayloadRule.NONE : rule, 0);
    }

    /**
     * The saved data of the block entity at {@code pos}, compressed, or a zero-length marker when it is over
     * the per-block cap. Null for blocks without one, when saving contents is off, or when saving it fails
     * (a modded block entity; the block is still recorded, and the first failure of each kind is logged).
     */
    private byte[] contents(LevelAccessor level, BlockPos pos, BlockState state, String handler) {
        if (!state.hasBlockEntity()) {
            return null;
        }
        BlockLogSettings s = module.settings();
        if (!s.saveContents()) {
            return null;
        }
        try {
            BlockEntity be = level.getBlockEntity(pos);
            return be == null ? null : Nbt.compressCapped(be.saveWithFullMetadata(level.registryAccess()), s.contentsMaxKBPerBlock());
        } catch (Throwable t) {
            warn(handler, t);
            return null;
        }
    }

    private void offer(BlockLogRecord record) {
        BlockLogWriter w = module.writer();
        if (w != null) {
            w.offer(record);
        }
    }

    /** One call per event, so an explosion is one batch. */
    private void offerAll(List<BlockLogRecord> records) {
        BlockLogWriter w = module.writer();
        if (w != null && !records.isEmpty()) {
            w.offerAll(records);
        }
    }

    private boolean ignored(String world) {
        BlockLogSettings s = module.settings();
        return s.ignoredWorlds().contains(world);
    }

    /** A player, or {@code #<name>} for a mod's fake player (a machine). */
    private static Actor actor(Player p) {
        return p instanceof FakePlayer ? Actor.cause(name(p)) : Actor.player(p.getUUID(), name(p));
    }

    static String name(Player p) {
        return String.valueOf(p.getGameProfile().getName());
    }

    /** The dimension id, or null for a client-side or unknown level. */
    static String world(LevelAccessor level) {
        return level instanceof Level l && !l.isClientSide() ? l.dimension().location().toString() : null;
    }

    static String blockId(BlockState state) {
        return id(BuiltInRegistries.BLOCK.getKey(state.getBlock()));
    }

    private static String entityId(Entity entity) {
        return id(BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType()));
    }

    static String id(ResourceLocation key) {
        return key == null ? "unknown" : key.toString();
    }

    /** Logs the first failure of each handler kind with its stack trace, then stays quiet for it. */
    private void warn(String handler, Throwable t) {
        if (warned.add(handler)) {
            ServerMultiTool.LOGGER.warn("Block Log {} recording failed ({}); the game goes on and further "
                    + "failures here are not logged.", handler, t.getClass().getSimpleName(), t);
        }
    }
}
