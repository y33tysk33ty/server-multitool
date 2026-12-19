package servermultitool.core.blocklog;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import servermultitool.core.blocklog.RollbackStep.SetBlock;

/**
 * Decides what undoing a rollback changes: every spot the rollback changed goes back to what it held just
 * before (its saved snapshot, block and contents). A spot counts as changed after the rollback when someone
 * has a newer record there, the block there now is not the one the rollback left, or its container holds
 * something other than what the rollback left (hoppers, pipes and storage mods are not logged).
 */
public final class UndoPlanner {
    private static final String AIR = "minecraft:air";

    private UndoPlanner() {}

    /**
     * What undoing a rollback will do.
     *
     * @param steps one {@link SetBlock} per spot (record id 0), newest snapshot first
     * @param payloads each step's saved block entity data by its {@code payloadLogId} (negative keys)
     * @param changed spots changed after the rollback, as far as known now
     * @param checkAtApply spots whose chunk was not loaded at the preview, with the block the rollback left
     *     there; with "skip changed spots" the undo checks them when it reaches them (empty: restore all)
     * @param contents the container fingerprints of the steps' spots; with "skip changed spots" the undo checks
     *     each again when it reaches it (empty: restore all)
     */
    public record UndoPlan(List<RollbackStep> steps, Map<Long, byte[]> payloads, Set<Position> changed,
            Map<Position, String> checkAtApply, Map<Position, ContentsHash.Check> contents) {

        public UndoPlan {
            steps = List.copyOf(steps);
            payloads = Map.copyOf(payloads);
            changed = Set.copyOf(changed);
            checkAtApply = Map.copyOf(checkAtApply);
            contents = Map.copyOf(contents);
        }

        /** For "skip changed spots": without the changed spots; the unloaded ones are still checked on the way. */
        public UndoPlan withoutChanged() {
            List<RollbackStep> kept = new ArrayList<>();
            Map<Long, byte[]> keptData = new HashMap<>();
            Map<Position, ContentsHash.Check> keptContents = new HashMap<>();
            for (RollbackStep s : steps) {
                if (changed.contains(s.pos())) continue;
                kept.add(s);
                byte[] data = payloads.get(((SetBlock) s).payloadLogId());
                if (data != null) keptData.put(((SetBlock) s).payloadLogId(), data);
                ContentsHash.Check c = contents.get(s.pos());
                if (c != null) keptContents.put(s.pos(), c);
            }
            return new UndoPlan(kept, keptData, Set.of(), checkAtApply, keptContents);
        }

        /**
         * The same plan without the saved block entity data (the steps keep their keys), so a waiting preview
         * holds little; get the data again with {@link UndoPlanner#dataFor}.
         */
        public UndoPlan withoutData() {
            return new UndoPlan(steps, Map.of(), changed, checkAtApply, contents);
        }

        /**
         * For a rollback a crash cut off: the crash may have kept any part of its changes, so a spot that holds
         * something unexpected is no sign that someone changed it. Only newer records count, and nothing is
         * checked on the way; all other spots are put back, which is what repairs them.
         */
        public UndoPlan afterCrash(Set<Position> changedByRecords) {
            Set<Position> touched = new LinkedHashSet<>(changed);
            touched.retainAll(changedByRecords);
            return new UndoPlan(steps, payloads, touched, Map.of(), Map.of());
        }

        /** For "restore all": every spot, nothing checked on the way. */
        public UndoPlan restoreAll() {
            return new UndoPlan(steps, payloads, changed, Map.of(), Map.of());
        }
    }

    /**
     * The block id the rollback left at each spot where it put a block: the state of the oldest of its records
     * there (applied last), plus the other half of a door, tall plant or bed. Spots it only changed the contents
     * of are not included.
     *
     * @param newestFirst the records the rollback undid
     */
    public static Map<Position, String> leftByRollback(List<BlockLogRecord> newestFirst) {
        Map<Position, String> out = new LinkedHashMap<>();
        for (BlockLogRecord r : newestFirst) {
            String state = switch (r.action()) {
                case BREAK, EXPLOSION -> r.detail();
                case PLACE -> r.extra().isEmpty() ? AIR : r.extra();
                default -> null;
            };
            if (state == null) continue;
            Position pos = new Position(r.world(), r.x(), r.y(), r.z());
            out.put(pos, RollbackPlanner.blockId(state));
            Optional<OtherHalf> other = OtherHalf.of(pos, state);
            other.ifPresent(o -> out.put(o.pos(), RollbackPlanner.blockId(o.state())));
        }
        return out;
    }

    /**
     * The saved block entity data for these steps, by their payload keys, from the same snapshots (in the same
     * order) the plan was made from.
     */
    public static Map<Long, byte[]> dataFor(List<Snapshot> newestFirst, List<RollbackStep> steps) {
        Map<Long, byte[]> out = new HashMap<>();
        for (RollbackStep s : steps) {
            long key = ((SetBlock) s).payloadLogId();
            int i = (int) (-key - 1);
            if (key < 0 && i < newestFirst.size()) {
                byte[] data = newestFirst.get(i).data();
                if (data != null && data.length > 0) out.put(key, data);
            }
        }
        return out;
    }

    /** The same, for a rollback that left no container fingerprints. */
    public static UndoPlan plan(List<Snapshot> newestFirst, Map<Position, String> leftByRollback,
            Function<Position, String> currentBlockOrNull, Set<Position> changedByRecords) {
        return plan(newestFirst, leftByRollback, currentBlockOrNull, changedByRecords, Map.of(), p -> null);
    }

    /**
     * @param newestFirst the rollback's snapshots; only the earliest of each spot is used, since that is what
     *     the spot held before the rollback first changed it
     * @param leftByRollback from {@link #leftByRollback}; a spot not in it is expected to hold its snapshot's block
     * @param currentBlockOrNull the block id at a spot now, or null when its chunk is not loaded
     * @param changedByRecords spots with a newer record than the rollback
     * @param contents the rollback's container fingerprints by spot; a spot without one counts as unchanged
     *     inside
     * @param currentContentsOrNull the container fingerprint at a spot now ({@link ContentsHash#NONE} for no
     *     container), or null when its chunk is not loaded; asked only for spots in {@code contents}
     */
    public static UndoPlan plan(List<Snapshot> newestFirst, Map<Position, String> leftByRollback,
            Function<Position, String> currentBlockOrNull, Set<Position> changedByRecords,
            Map<Position, ContentsHash.Check> contents, Function<Position, String> currentContentsOrNull) {
        Map<Position, Integer> earliest = new HashMap<>();
        for (int i = 0; i < newestFirst.size(); i++) {
            earliest.put(newestFirst.get(i).pos(), i);
        }
        List<RollbackStep> steps = new ArrayList<>();
        Map<Long, byte[]> payloads = new HashMap<>();
        Set<Position> changed = new LinkedHashSet<>();
        Map<Position, String> checkAtApply = new LinkedHashMap<>();
        Map<Position, ContentsHash.Check> checks = new HashMap<>();
        for (int i = 0; i < newestFirst.size(); i++) {
            Snapshot s = newestFirst.get(i);
            if (earliest.get(s.pos()) != i) continue;
            long key = 0;
            if (s.data() != null && s.data().length > 0) {
                key = -(i + 1L);
                payloads.put(key, s.data());
            }
            steps.add(new SetBlock(s.pos(), s.state(), key, 0));
            ContentsHash.Check check = contents.get(s.pos());
            if (check != null) checks.put(s.pos(), check);
            String before = RollbackPlanner.blockId(s.state());
            String expected = leftByRollback.getOrDefault(s.pos(), before);
            String now = currentBlockOrNull.apply(s.pos());
            if (now != null && !changedByRecords.contains(s.pos()) && !before.equals(expected)
                    && RollbackPlanner.blockId(now).equals(before)) {
                // already as before the rollback (an earlier undo stopped after putting it back); a newer
                // record means someone else put that block there, so it counts as changed below
                continue;
            }
            if (changedByRecords.contains(s.pos())) {
                changed.add(s.pos());
            } else if (now == null) {
                checkAtApply.put(s.pos(), expected);
            } else if (!RollbackPlanner.blockId(now).equals(expected)) {
                changed.add(s.pos());
            } else if (check != null) {
                String inside = currentContentsOrNull.apply(s.pos());
                if (inside != null && !check.unchanged(inside)) {
                    changed.add(s.pos()); // items moved by something Block Log does not log
                }
            }
        }
        return new UndoPlan(steps, payloads, changed, checkAtApply, checks);
    }
}
