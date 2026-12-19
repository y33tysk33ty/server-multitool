package servermultitool.core.playtime;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.UUID;
import org.junit.jupiter.api.Test;

class InputWatchTest {
    private final InputWatch watch = new InputWatch();
    private final UUID id = UUID.randomUUID();

    @Test
    void anotherHotbarSlotOrSneakingIsInputButHoldingIsNot() {
        assertFalse(watch.changed(id, 0, false), "the first look only remembers");
        assertFalse(watch.changed(id, 0, false));
        assertTrue(watch.changed(id, 3, false));
        assertFalse(watch.changed(id, 3, false));
        assertTrue(watch.changed(id, 3, true));
        assertFalse(watch.changed(id, 3, true), "a weight on the sneak key");
        assertTrue(watch.changed(id, 3, false));
    }

    @Test
    void clickingTheSameSlotOverAndOverIsAnAutoclicker() {
        assertFalse(watch.clicked(id, 12));
        assertFalse(watch.clicked(id, 12));
        assertTrue(watch.clicked(id, 13));
        assertFalse(watch.clicked(id, 13));
        assertTrue(watch.clicked(id, 12));
    }

    @Test
    void forgettingStartsFresh() {
        watch.changed(id, 0, false);
        watch.clicked(id, 1);
        watch.forget(id);
        assertFalse(watch.changed(id, 5, true));
        assertFalse(watch.clicked(id, 2));
    }

    @Test
    void playersAreSeparate() {
        UUID other = UUID.randomUUID();
        watch.changed(id, 0, false);
        watch.clicked(id, 1);
        assertFalse(watch.changed(other, 4, false));
        assertFalse(watch.clicked(other, 2));
    }
}
