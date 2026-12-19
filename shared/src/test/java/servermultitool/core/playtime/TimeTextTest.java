package servermultitool.core.playtime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class TimeTextTest {
    @Test
    void parsesUnits() {
        assertEquals(300, TimeText.parseSeconds("5m"));
        assertEquals(36000, TimeText.parseSeconds("10h"));
        assertEquals(5400, TimeText.parseSeconds("1h30m"));
        assertEquals(86400, TimeText.parseSeconds("1d"));
        assertEquals(7205, TimeText.parseSeconds(" 2H 5S "));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "10", "5x", "h", "0m", "  "})
    void rejectsBadText(String text) {
        assertThrows(IllegalArgumentException.class, () -> TimeText.parseSeconds(text));
    }

    @Test
    void rejectsNull() {
        assertThrows(IllegalArgumentException.class, () -> TimeText.parseSeconds(null));
    }

    @Test
    void formats() {
        assertEquals("1h30m", TimeText.format(5400));
        assertEquals("5m", TimeText.format(300));
        assertEquals("0s", TimeText.format(0));
        assertEquals("60h", TimeText.format(216000));
        assertEquals("1h5s", TimeText.format(3605));
    }

    @Test
    void zeroIsAllowedOnlyWhereAsked() {
        assertEquals(0, TimeText.parseAllowZero("0"));
        assertEquals(0, TimeText.parseAllowZero("0s"));
        assertEquals(0, TimeText.parseAllowZero(" 0m "));
        assertEquals(5400, TimeText.parseAllowZero("1h30m"));
        assertThrows(IllegalArgumentException.class, () -> TimeText.parseAllowZero("10"));
        assertThrows(IllegalArgumentException.class, () -> TimeText.parseAllowZero(""));
        assertThrows(IllegalArgumentException.class, () -> TimeText.parseSeconds("0"));
    }

    @Test
    void longRowsOfPartsDoNotOverflow() {
        assertThrows(IllegalArgumentException.class, () -> TimeText.parseSeconds("1000000000d".repeat(200_000)));
    }
}
