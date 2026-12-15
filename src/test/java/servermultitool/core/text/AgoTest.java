package servermultitool.core.text;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class AgoTest {
    @Test
    void formatsSecondsAndClampsNegative() {
        assertEquals("0s", Ago.seconds(-5_000));
        assertEquals("0s", Ago.seconds(999));
        assertEquals("42s", Ago.seconds(42_500));
        assertEquals("3600s", Ago.seconds(3_600_000));
    }
}
