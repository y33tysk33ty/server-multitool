package servermultitool.core.lag.fix;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/** Which entities a clear removes: dropped items and XP orbs by exact type, never protected ones. */
public final class ClearPlan {
    public static final Set<String> TYPES = Set.of("minecraft:item", "minecraft:experience_orb");

    private ClearPlan() {
    }

    public static List<Integer> choose(List<CullPlan.Candidate> candidates, ProtectionRules rules) {
        List<Integer> out = new ArrayList<>();
        for (CullPlan.Candidate c : candidates) {
            if (TYPES.contains(c.facts().typeId()) && !rules.isProtected(c.facts())) {
                out.add(c.id());
            }
        }
        return List.copyOf(out);
    }
}
