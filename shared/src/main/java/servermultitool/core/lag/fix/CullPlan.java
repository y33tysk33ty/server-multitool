package servermultitool.core.lag.fix;

import java.util.ArrayList;
import java.util.List;

/** Which entities a cull removes: unprotected ones of the target type, all but {@code leave} of them. */
public final class CullPlan {
    /** One entity found in the area: its game id and what the protection rules need to know. */
    public record Candidate(int id, EntityFacts facts) {
    }

    private CullPlan() {
    }

    public static List<Integer> choose(List<Candidate> candidates, ProtectionRules rules, int leave,
                                       String targetType) {
        List<Integer> eligible = new ArrayList<>();
        for (Candidate c : candidates) {
            if (c.facts().typeId().equals(targetType) && !rules.isProtected(c.facts())) {
                eligible.add(c.id());
            }
        }
        int keep = Math.max(0, leave);
        if (eligible.size() <= keep) {
            return List.of();
        }
        return List.copyOf(eligible.subList(keep, eligible.size()));
    }
}
