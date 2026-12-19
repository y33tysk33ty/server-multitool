package servermultitool.core.playtime;

import java.util.List;

/** At {@code seconds} of active time a player gets a rank ({@code rankId}, may be blank), a message and commands. */
public record Milestone(long seconds, String rankId, String message, List<String> commands) {
    public Milestone {
        rankId = rankId == null ? "" : rankId.strip();
        message = message == null ? "" : message;
        commands = commands == null ? List.of() : List.copyOf(commands);
    }

    public boolean hasRank() {
        return !rankId.isEmpty();
    }

    /** How it is remembered as given: the rank's id, or its time when it has no rank. */
    public String key() {
        return hasRank() ? rankId : "time:" + seconds;
    }
}
