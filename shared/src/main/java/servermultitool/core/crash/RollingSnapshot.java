package servermultitool.core.crash;

import java.util.List;
import java.util.Optional;

/** A small health picture saved regularly, so the next start can explain a hard kill. */
public record RollingSnapshot(long timeMillis, double tps, double mspt, long memUsed, long memMax,
                              List<String> players, Optional<String> hotspot, long uptimeSeconds) {
    public RollingSnapshot {
        players = List.copyOf(players);
    }
}
