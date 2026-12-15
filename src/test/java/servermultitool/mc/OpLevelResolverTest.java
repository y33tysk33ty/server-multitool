package servermultitool.mc;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class OpLevelResolverTest {
    @Test
    void levelEqualToRequiredAllows() {
        assertTrue(OpLevelResolver.opLevelAllows(2, 2));
    }

    @Test
    void lowerLevelDenies() {
        assertFalse(OpLevelResolver.opLevelAllows(1, 2));
    }

    @Test
    void requiredZeroAllowsEveryone() {
        assertTrue(OpLevelResolver.opLevelAllows(4, 0));
    }
}
