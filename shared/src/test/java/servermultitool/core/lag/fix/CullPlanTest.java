package servermultitool.core.lag.fix;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

class CullPlanTest {
    private static final String COW = "minecraft:cow";
    private final ProtectionRules rules = new ProtectionRules(List.of());

    private static EntityFacts plain(String type) {
        return new EntityFacts(type, Set.of(), false, false, false, false, false, false);
    }

    private static EntityFacts named(String type) {
        return new EntityFacts(type, Set.of(), false, true, false, false, false, false);
    }

    @Test
    void keepsLeaveCount() {
        List<CullPlan.Candidate> all = new ArrayList<>();
        for (int i = 0; i < 20; i++) {
            all.add(new CullPlan.Candidate(i, plain(COW)));
        }
        List<Integer> removed = CullPlan.choose(all, rules, 5, COW);
        assertEquals(15, removed.size());
    }

    @Test
    void keepsEveryoneWhenFewerThanLeave() {
        List<CullPlan.Candidate> all = List.of(new CullPlan.Candidate(1, plain(COW)));
        assertTrue(CullPlan.choose(all, rules, 5, COW).isEmpty());
    }

    @Test
    void neverPicksProtected() {
        List<CullPlan.Candidate> all = new ArrayList<>();
        all.add(new CullPlan.Candidate(100, named(COW)));
        for (int i = 0; i < 10; i++) {
            all.add(new CullPlan.Candidate(i, plain(COW)));
        }
        List<Integer> removed = CullPlan.choose(all, rules, 0, COW);
        assertEquals(10, removed.size());
        assertTrue(!removed.contains(100));
    }

    @Test
    void protectedDoNotCountTowardLeave() {
        List<CullPlan.Candidate> all = new ArrayList<>();
        for (int i = 0; i < 3; i++) {
            all.add(new CullPlan.Candidate(100 + i, named(COW)));
        }
        for (int i = 0; i < 4; i++) {
            all.add(new CullPlan.Candidate(i, plain(COW)));
        }
        assertEquals(2, CullPlan.choose(all, rules, 2, COW).size());
    }

    @Test
    void onlyTargetType() {
        List<CullPlan.Candidate> all = List.of(new CullPlan.Candidate(1, plain(COW)),
                new CullPlan.Candidate(2, plain("minecraft:pig")), new CullPlan.Candidate(3, plain("minecraft:pig")));
        assertEquals(List.of(1), CullPlan.choose(all, rules, 0, COW));
    }
}
