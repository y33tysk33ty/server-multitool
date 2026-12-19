package servermultitool.core.activity;

import java.util.HashMap;
import java.util.Map;
import java.util.OptionalLong;
import java.util.UUID;

/** Tracks since when each player has stayed around one spot. */
public final class AreaPresence {
    private record Anchor(String dim, int x, int z, long sinceMillis) {}

    private final int radiusBlocks;
    private final Map<UUID, Anchor> anchors = new HashMap<>();

    public AreaPresence(int radiusBlocks) {
        this.radiusBlocks = radiusBlocks;
    }

    public synchronized void update(UUID player, String dim, int x, int z, long nowMillis) {
        Anchor a = anchors.get(player);
        if (a == null || !a.dim().equals(dim) || distance(a, x, z) > radiusBlocks) {
            anchors.put(player, new Anchor(dim, x, z, nowMillis));
        }
    }

    public synchronized OptionalLong enteredAt(UUID player) {
        Anchor a = anchors.get(player);
        return a == null ? OptionalLong.empty() : OptionalLong.of(a.sinceMillis());
    }

    public synchronized void remove(UUID player) {
        anchors.remove(player);
    }

    private static double distance(Anchor a, int x, int z) {
        double dx = (double) x - a.x();
        double dz = (double) z - a.z();
        return Math.sqrt(dx * dx + dz * dz);
    }
}
