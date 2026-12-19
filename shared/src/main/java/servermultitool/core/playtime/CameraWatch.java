package servermultitool.core.playtime;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Tells whether a player turned their camera. Water flow and autoclickers move and click for a player but
 * never turn their view, so a turn is real input. The angle is remembered from the first sample and from
 * each counted turn, so slow turns below the threshold still add up.
 */
public final class CameraWatch {
    private record Angle(float yaw, float pitch) {}

    private final Map<UUID, Angle> last = new HashMap<>();

    /** True when the view moved at least {@code thresholdDegrees} (yaw or pitch) since the last counted angle. */
    public boolean turned(UUID id, float yaw, float pitch, double thresholdDegrees) {
        Angle before = last.get(id);
        if (before == null) {
            last.put(id, new Angle(yaw, pitch));
            return false;
        }
        double dYaw = Math.abs(wrap(yaw - before.yaw()));
        double dPitch = Math.abs(pitch - before.pitch());
        if (Math.max(dYaw, dPitch) < thresholdDegrees) return false;
        last.put(id, new Angle(yaw, pitch));
        return true;
    }

    /** The player left; the next sample starts fresh. */
    public void forget(UUID id) {
        last.remove(id);
    }

    private static double wrap(double degrees) {
        double d = degrees % 360;
        if (d > 180) d -= 360;
        if (d < -180) d += 360;
        return d;
    }
}
