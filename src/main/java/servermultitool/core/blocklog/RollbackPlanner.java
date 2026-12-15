package servermultitool.core.blocklog;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import servermultitool.core.blocklog.RollbackStep.AddItems;
import servermultitool.core.blocklog.RollbackStep.RemoveItems;
import servermultitool.core.blocklog.RollbackStep.SetBlock;

/**
 * Decides what a rollback changes. Input is newest first so a spot ends at its earliest recorded state.
 * Records already rolled back are never passed in: the store's candidates query leaves them out, which is
 * what stops a second rollback of the same records from adding items twice.
 *
 * <p>A put and a take of the same item by the same player at the same container cancel out first (as far as
 * their amounts match), so a pair whose item details were kept for only one of them can't turn into an item
 * given back without the matching one taken out.
 */
public final class RollbackPlanner {
    private static final String ENDER = "ender";
    private static final String AIR = "minecraft:air";

    private RollbackPlanner() {}

    /** The same, with no item details known: puts and takes cancel out by item id alone. */
    public static RollbackPlan plan(List<StoredRecord> newestFirst,
            Function<StoredRecord, Optional<String>> placerOf, Set<Position> changedLater) {
        return plan(newestFirst, placerOf, changedLater, s -> Optional.empty());
    }

    /**
     * @param placerOf who placed the block (BREAK: the broken block; TAKE: the container) as a player key, if known
     * @param changedLater positions edited after the records, only counted here
     * @param detailsOf the saved item details of a put or take that kept them ({@link StoredRecord#hasPayload});
     *     asked only for records that might cancel out. A put and a take whose details are both known cancel out
     *     only when they are the same bytes.
     */
    public static RollbackPlan plan(List<StoredRecord> newestFirst,
            Function<StoredRecord, Optional<String>> placerOf, Set<Position> changedLater,
            Function<StoredRecord, Optional<byte[]>> detailsOf) {
        Map<Long, Integer> left = netItems(newestFirst, detailsOf);
        List<RollbackStep> steps = new ArrayList<>();
        List<RollbackPlan.StepInfo> infos = new ArrayList<>();
        int own = 0;
        int ender = 0;
        for (StoredRecord s : newestFirst) {
            BlockLogRecord r = s.record();
            if (r.rollbackId() != 0) continue; // already rolled back; the store leaves these out, this is a guard
            Position pos = new Position(r.world(), r.x(), r.y(), r.z());
            long payloadId = s.hasPayload() ? s.id() : 0;
            switch (r.action()) {
                case BREAK, EXPLOSION -> {
                    if (r.action() == Action.BREAK && isOwn(placerOf, s)) {
                        own++;
                        continue;
                    }
                    steps.add(new SetBlock(pos, r.detail(), payloadId, s.id()));
                    infos.add(new RollbackPlan.StepInfo(r.action(), s.payloadDropped()));
                }
                case PLACE -> {
                    steps.add(new SetBlock(pos, r.extra().isEmpty() ? AIR : r.extra(), 0, s.id()));
                    infos.add(new RollbackPlan.StepInfo(Action.PLACE, false));
                }
                case CONTAINER_TAKE -> {
                    int n = left.getOrDefault(s.id(), r.amount());
                    if (ENDER.equals(r.detail())) {
                        ender++;
                    } else if (n <= 0) {
                        continue; // cancelled out by a put of the same item
                    } else if (isOwn(placerOf, s)) {
                        own++;
                    } else {
                        steps.add(new AddItems(pos, r.target(), n, payloadId, s.id()));
                        infos.add(new RollbackPlan.StepInfo(Action.CONTAINER_TAKE, s.payloadDropped()));
                    }
                }
                case CONTAINER_PUT -> {
                    int n = left.getOrDefault(s.id(), r.amount());
                    if (ENDER.equals(r.detail())) {
                        ender++;
                    } else if (n <= 0) {
                        continue; // cancelled out by a take of the same item
                    } else {
                        steps.add(new RemoveItems(pos, r.target(), n, payloadId, s.id()));
                        infos.add(new RollbackPlan.StepInfo(Action.CONTAINER_PUT, false));
                    }
                }
                default -> { }
            }
        }
        return RollbackPlan.build(steps, infos, changedLater, own, ender);
    }

    /** Who did it, where, and which item: puts and takes cancel out only within one of these. */
    private record ItemSpot(String actorKey, Position pos, String itemId) {}

    /** A put or take still open for cancelling, with what is left of its amount. */
    private static final class Open {
        final StoredRecord rec;
        int left;

        Open(StoredRecord rec) {
            this.rec = rec;
            this.left = rec.record().amount();
        }
    }

    /**
     * Cancels puts against takes (either order) of the same item by the same actor at the same container, oldest
     * first. Returns what is left of the amount of each put or take that cancelled at least partly; the others
     * keep their full amount. Ender chest records are left out (they are never rolled back).
     */
    private static Map<Long, Integer> netItems(List<StoredRecord> newestFirst,
            Function<StoredRecord, Optional<byte[]>> detailsOf) {
        Map<ItemSpot, List<Open>> puts = new HashMap<>();
        Map<ItemSpot, List<Open>> takes = new HashMap<>();
        Map<Long, Integer> left = new HashMap<>();
        Map<Long, Optional<byte[]>> details = new HashMap<>();
        for (int i = newestFirst.size() - 1; i >= 0; i--) {
            StoredRecord s = newestFirst.get(i);
            BlockLogRecord r = s.record();
            boolean put = r.action() == Action.CONTAINER_PUT;
            if ((!put && r.action() != Action.CONTAINER_TAKE) || ENDER.equals(r.detail()) || r.rollbackId() != 0
                    || r.amount() <= 0) {
                continue;
            }
            ItemSpot key = new ItemSpot(r.actor().key(), new Position(r.world(), r.x(), r.y(), r.z()), r.target());
            List<Open> others = (put ? takes : puts).get(key);
            Open mine = new Open(s);
            if (others != null) {
                for (Open o : others) {
                    if (mine.left == 0) break;
                    if (o.left == 0 || !sameItem(mine.rec, o.rec, detailsOf, details)) continue;
                    int n = Math.min(mine.left, o.left);
                    mine.left -= n;
                    o.left -= n;
                    left.put(o.rec.id(), o.left);
                    left.put(mine.rec.id(), mine.left);
                }
            }
            if (mine.left > 0) {
                (put ? puts : takes).computeIfAbsent(key, k -> new ArrayList<>()).add(mine);
            }
        }
        return left;
    }

    /** Same item kind: same id (already grouped), and the same details when both kept them. */
    private static boolean sameItem(StoredRecord a, StoredRecord b, Function<StoredRecord, Optional<byte[]>> detailsOf,
            Map<Long, Optional<byte[]>> cache) {
        Optional<byte[]> da = details(a, detailsOf, cache);
        Optional<byte[]> db = details(b, detailsOf, cache);
        return da.isEmpty() || db.isEmpty() || Arrays.equals(da.get(), db.get());
    }

    private static Optional<byte[]> details(StoredRecord s, Function<StoredRecord, Optional<byte[]>> detailsOf,
            Map<Long, Optional<byte[]>> cache) {
        if (!s.hasPayload()) {
            return Optional.empty();
        }
        return cache.computeIfAbsent(s.id(), id -> detailsOf.apply(s));
    }

    /**
     * The block each spot should hold if nobody changed it since these records: for the newest record at a
     * spot, air after a break or explosion, the placed block after a place. Spots whose newest record is a
     * container change are left out (the block itself was not changed). Block ids only, as from {@link #blockId}.
     */
    public static Map<Position, String> leftBehind(List<StoredRecord> newestFirst) {
        Map<Position, String> out = new LinkedHashMap<>();
        Set<Position> seen = new LinkedHashSet<>();
        for (StoredRecord s : newestFirst) {
            BlockLogRecord r = s.record();
            Position pos = new Position(r.world(), r.x(), r.y(), r.z());
            if (!seen.add(pos)) continue;
            switch (r.action()) {
                case BREAK, EXPLOSION -> out.put(pos, AIR);
                case PLACE -> out.put(pos, blockId(r.target()));
                default -> { }
            }
        }
        return out;
    }

    /**
     * The spots whose block now is not the expected one. {@code currentBlockOrNull} gives the block id there now,
     * or null when it can't be read without loading the chunk; those spots are not counted.
     */
    public static Set<Position> differing(Map<Position, String> expected, Function<Position, String> currentBlockOrNull) {
        Set<Position> out = new LinkedHashSet<>();
        expected.forEach((pos, want) -> {
            String now = currentBlockOrNull.apply(pos);
            if (now != null && !blockId(now).equals(blockId(want))) {
                out.add(pos);
            }
        });
        return out;
    }

    /** The block id of a state string ({@code minecraft:oak_log[axis=y]} → {@code minecraft:oak_log}); every air is air. */
    public static String blockId(String state) {
        if (state == null || state.isEmpty()) return AIR;
        int open = state.indexOf('[');
        String id = open < 0 ? state : state.substring(0, open);
        return id.equals("minecraft:cave_air") || id.equals("minecraft:void_air") ? AIR : id;
    }

    private static boolean isOwn(Function<StoredRecord, Optional<String>> placerOf, StoredRecord s) {
        return placerOf.apply(s).filter(k -> k.equals(s.record().actor().key())).isPresent();
    }
}
