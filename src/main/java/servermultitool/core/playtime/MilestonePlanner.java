package servermultitool.core.playtime;

import java.util.List;

/** Picks the milestones a player has reached but not been given yet. */
public final class MilestonePlanner {
    private MilestonePlanner() {
    }

    /** In the order of {@code milestones} (lowest time first). */
    public static List<Milestone> due(List<Milestone> milestones, PlayerRecord r, long safeSeconds) {
        return milestones.stream()
                .filter(m -> m.seconds() <= safeSeconds && !r.givenRanks().contains(m.key()))
                .toList();
    }
}
