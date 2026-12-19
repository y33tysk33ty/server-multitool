package servermultitool.core.lag.fix;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

class ClearPlanTest {
    private static EntityFacts facts(String type, boolean riding) {
        return new EntityFacts(type, Set.of(), false, false, false, false, riding, false);
    }

    @Test
    void onlyExactItemAndOrbTypes() {
        ProtectionRules rules = new ProtectionRules(List.of());
        List<CullPlan.Candidate> all = List.of(new CullPlan.Candidate(1, facts("minecraft:item", false)),
                new CullPlan.Candidate(2, facts("minecraft:experience_orb", false)),
                new CullPlan.Candidate(3, facts("othermod:fancy_item", false)),
                new CullPlan.Candidate(4, facts("minecraft:cow", false)));
        assertEquals(List.of(1, 2), ClearPlan.choose(all, rules));
    }

    @Test
    void protectedConfiguredTypeSurvives() {
        ProtectionRules rules = new ProtectionRules(List.of("minecraft:item"));
        List<CullPlan.Candidate> all = List.of(new CullPlan.Candidate(1, facts("minecraft:item", false)),
                new CullPlan.Candidate(2, facts("minecraft:experience_orb", false)));
        assertEquals(List.of(2), ClearPlan.choose(all, rules));
    }

    @Test
    void ridingItemSurvives() {
        ProtectionRules rules = new ProtectionRules(List.of());
        List<CullPlan.Candidate> all = List.of(new CullPlan.Candidate(1, facts("minecraft:item", true)));
        assertEquals(List.of(), ClearPlan.choose(all, rules));
    }
}
