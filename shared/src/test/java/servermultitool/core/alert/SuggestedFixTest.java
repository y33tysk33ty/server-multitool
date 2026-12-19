package servermultitool.core.alert;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.Optional;
import org.junit.jupiter.api.Test;

class SuggestedFixTest {
    @Test
    void oneArgConstructorHasNoCommand() {
        SuggestedFix f = new SuggestedFix("clear");
        assertEquals("clear", f.description());
        assertEquals(Optional.empty(), f.clickCommand());
    }
}
