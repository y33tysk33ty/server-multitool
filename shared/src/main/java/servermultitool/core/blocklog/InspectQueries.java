package servermultitool.core.blocklog;

import java.util.EnumSet;
import java.util.Optional;
import java.util.Set;

/** The lookups inspect mode runs for a clicked spot: that exact block, for as far back as the log goes. */
public final class InspectQueries {
    private InspectQueries() {
    }

    /** Placed, broken and blown-up blocks at the spot. */
    public static SearchQuery blockHistory(Position p) {
        return at(p, EnumSet.of(Action.PLACE, Action.BREAK, Action.EXPLOSION));
    }

    /** Items put into and taken out of the container at the spot. */
    public static SearchQuery containerHistory(Position p) {
        return at(p, EnumSet.of(Action.CONTAINER_PUT, Action.CONTAINER_TAKE));
    }

    private static SearchQuery at(Position p, Set<Action> actions) {
        return new SearchQuery(Optional.empty(), Optional.empty(), 0, Optional.of(p.world()),
                Optional.of(new int[] {p.x(), p.y(), p.z()}), 0, actions, Optional.empty(), 1);
    }
}
