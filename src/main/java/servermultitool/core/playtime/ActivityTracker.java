package servermultitool.core.playtime;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Adds active seconds to players once per second. Seconds since a player's last activity are held back (kept on
 * their record, so they survive leaving and restarts): they count toward ranks and pay only once the player does
 * something again, or are taken off when the timer marks the player AFK, if the settings say so.
 */
public final class ActivityTracker {
    /** The activity count seen last for each player; missing means 0, a player who only joined. */
    private final Map<UUID, Long> seen = new HashMap<>();

    /**
     * One second of play for this player. At most {@code maxHeldBack} seconds are held back (the AFK time from the
     * settings); past that nothing is counted until they do something, also when they leave and join in between.
     */
    public void tick(PlayerRecord r, AfkState s, boolean removeIdle, long maxHeldBack) {
        if (r.unconfirmedSeconds() > maxHeldBack) {
            // piled up by an older version (or a shorter AFK time now): the extra was never active time
            r.addSeconds(maxHeldBack - r.unconfirmedSeconds());
            r.setUnconfirmedSeconds(maxHeldBack);
        }
        Long before = seen.put(r.uuid(), s.activityCount());
        boolean active = s.activityCount() != (before == null ? 0 : before);
        if (!s.afk() && (active || r.unconfirmedSeconds() < maxHeldBack)) {
            r.addSeconds(1);
            r.setUnconfirmedSeconds(r.unconfirmedSeconds() + 1);
        }
        if (active) {
            // the second in which the activity shows up is confirmed too
            r.setUnconfirmedSeconds(0);
        } else if (s.timerAfk() && removeIdle) {
            r.addSeconds(-r.unconfirmedSeconds());
            r.setUnconfirmedSeconds(0);
        }
    }

    /** The player left. Their held-back seconds stay on the record. */
    public void forget(UUID uuid) {
        seen.remove(uuid);
    }
}
