package servermultitool.core.playtime;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.LongSupplier;

/** Who is AFK: after a while without activity, or at once with {@code /afk}. Any activity ends it. Server thread only. */
public final class AfkTracker {
    /** What counts as activity. */
    public enum Kind { CAMERA, INPUT, CHAT, COMMAND }

    /** After {@code /afk}, camera turns and keys are ignored this long, so letting go of them does not end it. */
    static final long CAMERA_GRACE_MS = 3_000;

    private static final class Session {
        long lastActivity;
        long count;
        boolean afk;
        boolean byTimer;
        long afkSince;
    }

    private final Map<UUID, Session> sessions = new HashMap<>();
    private final LongSupplier millis;

    /** {@code millis} must never jump back, so not the wall clock. */
    public AfkTracker(LongSupplier millis) {
        this.millis = millis;
    }

    public void join(UUID id) {
        sessions.put(id, fresh());
    }

    public void leave(UUID id) {
        sessions.remove(id);
    }

    /** The player did something. True when that ended their AFK. */
    public boolean activity(UUID id, Kind kind) {
        Session s = session(id);
        long now = millis.getAsLong();
        if ((kind == Kind.CAMERA || kind == Kind.INPUT) && s.afk && !s.byTimer && now - s.afkSince < CAMERA_GRACE_MS) {
            return false;
        }
        boolean ended = s.afk;
        active(s, now);
        return ended;
    }

    /** The {@code /afk} command: go AFK or come back. Returns whether they are AFK now. */
    public boolean toggle(UUID id) {
        Session s = session(id);
        long now = millis.getAsLong();
        boolean afk = !s.afk;
        active(s, now);
        s.afk = afk;
        s.afkSince = now;
        return afk;
    }

    /**
     * Another mod's {@code /afk}. Like {@link #toggle}, except that someone the timer marked already stays AFK: the other
     * mod only marks them now. Returns whether anything changed.
     */
    public boolean otherAfkCommand(UUID id) {
        Session s = session(id);
        if (s.afk && s.byTimer) {
            s.byTimer = false;
            s.afkSince = millis.getAsLong();
            return false;
        }
        toggle(id);
        return true;
    }

    /**
     * Another mod's {@code /afk} was typed, and that mod can tell whether they are AFK now. Returns whether anything
     * changed.
     */
    public boolean follow(UUID id, boolean afkThere) {
        Session s = session(id);
        boolean before = s.afk;
        long now = millis.getAsLong();
        active(s, now);
        s.afk = afkThere;
        s.afkSince = now;
        return before != afkThere;
    }

    /** Another mod's timer marked them, which is no activity. Returns whether anything changed. */
    public boolean markedElsewhere(UUID id) {
        Session s = session(id);
        if (s.afk) {
            return false;
        }
        s.afk = true;
        s.byTimer = true;
        s.afkSince = millis.getAsLong();
        return true;
    }

    /** Checks the timer. True when it marked the player AFK just now. */
    public boolean tick(UUID id, long timeoutSeconds) {
        Session s = session(id);
        long now = millis.getAsLong();
        if (s.afk || now - s.lastActivity < timeoutSeconds * 1000) {
            return false;
        }
        s.afk = true;
        s.byTimer = true;
        s.afkSince = now;
        return true;
    }

    public AfkState state(UUID id) {
        Session s = session(id);
        return new AfkState(s.afk, s.afk && s.byTimer, s.count);
    }

    private static void active(Session s, long now) {
        s.lastActivity = now;
        s.count++;
        s.afk = false;
        s.byTimer = false;
    }

    private Session session(UUID id) {
        return sessions.computeIfAbsent(id, k -> fresh());
    }

    private Session fresh() {
        Session s = new Session();
        s.lastActivity = millis.getAsLong();
        return s;
    }
}
