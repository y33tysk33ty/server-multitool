package servermultitool.core.activity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.util.UUID;
import org.junit.jupiter.api.Test;

class AreaPresenceTest {
    private static final String OW = "minecraft:overworld";
    private final UUID p = UUID.randomUUID();
    private final AreaPresence presence = new AreaPresence(48);

    @Test
    void staysWhileWithinRadius() {
        presence.update(p, OW, 0, 0, 1000);
        presence.update(p, OW, 48, 0, 2000);
        presence.update(p, OW, 30, 30, 3000);
        assertEquals(1000, presence.enteredAt(p).getAsLong());
    }

    @Test
    void resetsWhenMovedFar() {
        presence.update(p, OW, 0, 0, 1000);
        presence.update(p, OW, 49, 0, 2000);
        assertEquals(2000, presence.enteredAt(p).getAsLong());
        presence.update(p, OW, 49, 49, 3000);
        assertEquals(3000, presence.enteredAt(p).getAsLong());
    }

    @Test
    void resetsOnDimensionChange() {
        presence.update(p, OW, 0, 0, 1000);
        presence.update(p, "minecraft:the_nether", 0, 0, 2000);
        assertEquals(2000, presence.enteredAt(p).getAsLong());
    }

    @Test
    void removeForgets() {
        presence.update(p, OW, 0, 0, 1000);
        presence.remove(p);
        assertFalse(presence.enteredAt(p).isPresent());
    }
}
