package servermultitool.core.alert;

import static org.junit.jupiter.api.Assertions.*;

import java.util.Optional;
import org.junit.jupiter.api.Test;

class SeverityTest {
    @Test
    void parseIsLenient() {
        assertEquals(Optional.of(Severity.WARNING), Severity.parse(" warning "));
        assertEquals(Optional.empty(), Severity.parse("warn"));
        assertTrue(Severity.CRITICAL.atLeast(Severity.WARNING));
        assertFalse(Severity.INFO.atLeast(Severity.WARNING));
    }
}
