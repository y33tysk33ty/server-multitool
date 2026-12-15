package servermultitool.core.blocklog;

import java.util.Optional;
import java.util.Set;

/**
 * A parsed block log search. Empty options and an empty action set mean "no filter".
 *
 * @param actorKey exact actor key (player UUID or {@code #cause})
 * @param actorName display name, matched case-insensitively; used when the key is unknown
 * @param sinceMillis only records at or after this time (0 for no limit)
 * @param world world id
 * @param center x, y, z of the search centre
 * @param radius blocks around the centre, applied to x/z and to y
 * @param page 1-based result page
 */
public record SearchQuery(
        Optional<String> actorKey,
        Optional<String> actorName,
        long sinceMillis,
        Optional<String> world,
        Optional<int[]> center,
        int radius,
        Set<Action> actions,
        Optional<String> target,
        int page) {}
