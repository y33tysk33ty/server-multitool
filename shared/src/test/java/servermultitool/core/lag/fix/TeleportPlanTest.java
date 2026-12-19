package servermultitool.core.lag.fix;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.OptionalInt;
import org.junit.jupiter.api.Test;

class TeleportPlanTest {
    @Test
    void safeTargetSpotIsUsed() {
        assertEquals(OptionalInt.of(70), TeleportPlan.pickY(70, true, 80, true, -64));
    }

    @Test
    void unsafeTargetFallsBackToSurface() {
        assertEquals(OptionalInt.of(80), TeleportPlan.pickY(0, false, 80, true, -64));
    }

    @Test
    void voidColumnIsRefused() {
        assertEquals(OptionalInt.empty(), TeleportPlan.pickY(0, false, -64, true, -64));
    }

    @Test
    void unsafeSurfaceIsRefused() {
        assertEquals(OptionalInt.empty(), TeleportPlan.pickY(0, false, 120, false, 0));
    }
}
