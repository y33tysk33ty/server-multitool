package servermultitool.core.blocklog;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.util.Optional;
import org.junit.jupiter.api.Test;

class ActionTest {
    @Test
    void rollbackAndUndoAreNotSearchFilterWords() {
        assertFalse(Action.filterWords().contains("rollback"));
        assertFalse(Action.filterWords().contains("undo"));
        assertEquals(Optional.empty(), Action.filterWord("rollback"));
        assertEquals(Optional.empty(), Action.filterWord("undo"));
        assertEquals("rollback", Action.ROLLBACK.id());
        assertEquals("undo", Action.UNDO.id());
    }
}
