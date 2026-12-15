package servermultitool;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class ScaffoldTest {
    @Test
    void modIdIsStable() {
        assertEquals("servermultitool", ServerMultiTool.MOD_ID);
    }
}
