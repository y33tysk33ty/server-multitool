package servermultitool.core.blocklog;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.EnumSet;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class InspectQueriesTest {
    private static final Position SPOT = new Position("minecraft:overworld", 120, 64, -30);

    @Test
    void blockHistoryIsPlaceBreakAndExplosionAtExactlyThatSpotForAllTime() {
        SearchQuery q = InspectQueries.blockHistory(SPOT);
        assertEquals(EnumSet.of(Action.PLACE, Action.BREAK, Action.EXPLOSION), q.actions());
        assertExactSpot(q);
    }

    @Test
    void containerHistoryIsPutAndTakeAtExactlyThatSpotForAllTime() {
        SearchQuery q = InspectQueries.containerHistory(SPOT);
        assertEquals(EnumSet.of(Action.CONTAINER_PUT, Action.CONTAINER_TAKE), q.actions());
        assertExactSpot(q);
    }

    private static void assertExactSpot(SearchQuery q) {
        assertEquals(Optional.of("minecraft:overworld"), q.world());
        assertArrayEquals(new int[] {120, 64, -30}, q.center().orElseThrow());
        assertEquals(0, q.radius());
        assertEquals(0, q.sinceMillis());
        assertTrue(q.actorKey().isEmpty());
        assertTrue(q.actorName().isEmpty());
        assertTrue(q.target().isEmpty());
        assertEquals(1, q.page());
    }
}
