package servermultitool.core.activity;

import java.util.UUID;

public record ActivityEntry(
        UUID playerId,
        String playerName,
        ActivityType type,
        String target,
        String dimension,
        int x,
        int y,
        int z,
        long timeMillis) {

    /** The part of {@code target} before the colon, or "minecraft" when there is none. */
    public String targetNamespace() {
        int colon = target == null ? -1 : target.indexOf(':');
        return colon > 0 ? target.substring(0, colon) : "minecraft";
    }
}
