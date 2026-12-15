package servermultitool.core.blocklog;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * What a rollback will change, in order (newest record first), with the numbers for the staff summary.
 *
 * @param infos what each step came from, in the same order as {@code steps}
 */
public record RollbackPlan(List<RollbackStep> steps, Counts counts, List<StepInfo> infos) {

    /** Where a step came from; lets the counts be rebuilt when steps are dropped. */
    public record StepInfo(Action action, boolean contentsDropped) {}

    public record Counts(int blocksRestored, int blocksRemoved, int itemsBack, int containers, int changedLater,
            int withoutContents, int ownSkipped, int enderSkipped) {}

    public RollbackPlan {
        if (steps.size() != infos.size()) {
            throw new IllegalArgumentException("steps and infos must be the same length");
        }
        steps = List.copyOf(steps);
        infos = List.copyOf(infos);
    }

    static RollbackPlan build(List<RollbackStep> steps, List<StepInfo> infos, Set<Position> changedLater,
            int ownSkipped, int enderSkipped) {
        int restored = 0;
        int removed = 0;
        int items = 0;
        int later = 0;
        int without = 0;
        Set<Position> containers = new HashSet<>();
        for (int i = 0; i < steps.size(); i++) {
            RollbackStep s = steps.get(i);
            StepInfo info = infos.get(i);
            if (changedLater.contains(s.pos())) later++;
            if (info.contentsDropped()) without++;
            if (s instanceof RollbackStep.SetBlock) {
                if (info.action() == Action.PLACE) removed++;
                else restored++;
            } else if (s instanceof RollbackStep.AddItems a) {
                items += a.count();
                containers.add(a.pos());
            } else if (s instanceof RollbackStep.RemoveItems r) {
                containers.add(r.pos());
            }
        }
        return new RollbackPlan(steps, new Counts(restored, removed, items, containers.size(), later, without,
                ownSkipped, enderSkipped), infos);
    }

    /** The same steps with {@code changedLater} counted again for this set of changed spots. */
    public RollbackPlan withChanged(Set<Position> changed) {
        return build(steps, infos, changed, counts.ownSkipped(), counts.enderSkipped());
    }

    /**
     * The same plan without the steps at positions that were changed after the records; counts recomputed.
     * Expects the same set that was given to {@code plan}; changedLater is 0 afterwards.
     */
    public RollbackPlan withoutChanged(Set<Position> changed) {
        List<RollbackStep> keptSteps = new ArrayList<>();
        List<StepInfo> keptInfos = new ArrayList<>();
        for (int i = 0; i < steps.size(); i++) {
            if (!changed.contains(steps.get(i).pos())) {
                keptSteps.add(steps.get(i));
                keptInfos.add(infos.get(i));
            }
        }
        return build(keptSteps, keptInfos, Set.of(), counts.ownSkipped(), counts.enderSkipped());
    }
}
