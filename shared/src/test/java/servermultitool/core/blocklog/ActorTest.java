package servermultitool.core.blocklog;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class ActorTest {
    private static final UUID U = UUID.fromString("11111111-2222-3333-4444-555555555555");

    @Test
    void causeKeyGetsHash() {
        assertEquals("#tnt", Actor.cause("tnt").key());
    }

    @Test
    void playerActor() {
        Actor a = Actor.player(U, "Steve");
        assertTrue(a.isPlayer());
        assertEquals(U.toString(), a.key());
        assertEquals("Steve", a.display());
    }

    @Test
    void causeIsNotAPlayer() {
        assertFalse(Actor.cause("creeper").isPlayer());
    }

    @Test
    void creeperTargetingUsesPlayerKeyButIsNotThePlayersAction() {
        Actor a = Actor.creeperTargeting(U, "Steve");
        assertEquals("creeper (targeting Steve)", a.display());
        assertEquals(U.toString(), a.key());
        assertFalse(a.isPlayer());
    }

    @Test
    void actionIds() {
        assertEquals("put", Action.CONTAINER_PUT.id());
        assertEquals("take", Action.CONTAINER_TAKE.id());
        assertEquals("break", Action.BREAK.id());
    }

    @Test
    void filterWords() {
        assertEquals(Optional.of(Set.of(Action.PLACE)), Action.filterWord("place"));
        assertEquals(Optional.of(Set.of(Action.CONTAINER_PUT, Action.CONTAINER_TAKE)), Action.filterWord("container"));
        assertEquals(Optional.empty(), Action.filterWord("bogus"));
    }
}
