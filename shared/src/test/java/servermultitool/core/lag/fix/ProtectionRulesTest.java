package servermultitool.core.lag.fix;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

class ProtectionRulesTest {
    private static EntityFacts facts(String id, Set<String> tags, boolean player, boolean named, boolean owned,
                                     boolean leashed, boolean passengers, boolean boss) {
        return new EntityFacts(id, tags, player, named, owned, leashed, passengers, boss);
    }

    private static EntityFacts zombie() {
        return facts("minecraft:zombie", Set.of(), false, false, false, false, false, false);
    }

    private final ProtectionRules rules = new ProtectionRules(List.of());

    @Test
    void everyBuiltInRuleProtects() {
        List<EntityFacts> all = List.of(
                facts("minecraft:player", Set.of(), true, false, false, false, false, false),
                facts("minecraft:zombie", Set.of(), false, true, false, false, false, false),
                facts("minecraft:wolf", Set.of(), false, false, true, false, false, false),
                facts("minecraft:cow", Set.of(), false, false, false, true, false, false),
                facts("minecraft:horse", Set.of(), false, false, false, false, true, false),
                facts("modded:boss", Set.of(), false, false, false, false, false, true),
                facts("minecraft:armor_stand", Set.of(), false, false, false, false, false, false),
                facts("minecraft:item_frame", Set.of(), false, false, false, false, false, false),
                facts("minecraft:glow_item_frame", Set.of(), false, false, false, false, false, false),
                facts("minecraft:ender_dragon", Set.of(), false, false, false, false, false, false),
                facts("minecraft:wither", Set.of(), false, false, false, false, false, false),
                facts("modded:thing", Set.of("forge:bosses"), false, false, false, false, false, false));
        for (EntityFacts f : all) {
            assertTrue(rules.isProtected(f), f.toString());
        }
    }

    @Test
    void plainZombieNotProtected() {
        assertFalse(rules.isProtected(zombie()));
    }

    @Test
    void configuredIdProtects() {
        assertTrue(new ProtectionRules(List.of("minecraft:zombie")).isProtected(zombie()));
    }

    @Test
    void configuredTagProtects() {
        ProtectionRules r = new ProtectionRules(List.of("#mymod:keep"));
        assertTrue(r.isProtected(facts("minecraft:zombie", Set.of("mymod:keep"), false, false, false, false, false, false)));
        assertFalse(r.isProtected(zombie()));
    }
}
