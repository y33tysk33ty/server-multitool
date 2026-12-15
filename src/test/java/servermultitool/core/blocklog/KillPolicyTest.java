package servermultitool.core.blocklog;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Set;
import org.junit.jupiter.api.Test;

class KillPolicyTest {
    private static final KillPolicy NONE = new KillPolicy(Set.of(), Set.of());

    @Test
    void playerVictimIsRecorded() {
        assertTrue(NONE.recordKill("minecraft:player", Set.of(), true, false, false, false));
    }

    @Test
    void namedMobIsRecorded() {
        assertTrue(NONE.recordKill("minecraft:zombie", Set.of(), false, true, false, false));
    }

    @Test
    void tamedOrOwnedMobIsRecorded() {
        assertTrue(NONE.recordKill("minecraft:wolf", Set.of(), false, false, true, false));
    }

    @Test
    void villagerIsRecorded() {
        assertTrue(NONE.recordKill("minecraft:villager", Set.of(), false, false, false, true));
    }

    @Test
    void plainMobIsNotRecorded() {
        assertFalse(NONE.recordKill("minecraft:zombie", Set.of(), false, false, false, false));
    }

    @Test
    void extraIdIsRecorded() {
        KillPolicy p = new KillPolicy(Set.of("minecraft:cow"), Set.of());
        assertTrue(p.recordKill("minecraft:cow", Set.of(), false, false, false, false));
        assertFalse(p.recordKill("minecraft:pig", Set.of(), false, false, false, false));
    }

    @Test
    void extraTagIsRecorded() {
        KillPolicy p = new KillPolicy(Set.of(), Set.of("minecraft:raiders"));
        assertTrue(p.recordKill("minecraft:pillager", Set.of("minecraft:raiders"), false, false, false, false));
        assertFalse(p.recordKill("minecraft:pillager", Set.of(), false, false, false, false));
    }
}
