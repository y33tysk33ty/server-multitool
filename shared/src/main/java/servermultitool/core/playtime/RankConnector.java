package servermultitool.core.playtime;

import java.util.Optional;
import java.util.UUID;

/** One way to give ranks: a rank mod, or a command. */
public interface RankConnector {
    enum Result { ADDED, ALREADY_HAD, MISSING_RANK, UNAVAILABLE }

    /** Gives an online player a rank. */
    Result give(UUID player, String name, String rankId);

    /** Whether an online player has the rank; empty when this connector can't tell. */
    Optional<Boolean> has(UUID player, String rankId);

    /** The rank as players see it (§ colour codes), or its id when unknown. */
    String label(String rankId);

    /** For the log and {@code /activetime status}, such as "FTB Ranks". */
    String describe();
}
