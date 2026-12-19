package servermultitool.core.blocklog;

import java.util.HashMap;
import java.util.Map;

/**
 * Previews waiting for staff to confirm: one per staff member (the console counts as one), so a new preview of
 * any kind replaces the old one. A preview runs out after five minutes. Thread-safe.
 *
 * @param <T> what is waiting (the planned rollback or undo)
 */
public final class PendingActions<T> {
    public static final long EXPIRE_MILLIS = 5 * 60_000L;

    /** What {@link #take} found. */
    public enum Status {
        /** A preview of that kind was waiting; it is handed over and forgotten. */
        FOUND,
        /** A preview of that kind ran out; it is forgotten. */
        EXPIRED,
        /** Nothing of that kind is waiting. */
        NONE
    }

    /** {@code action} is set only for {@link Status#FOUND}. */
    public record Taken<T>(Status status, T action) {}

    private record Entry<T>(String kind, T action, long createdMillis) {}

    private final Map<String, Entry<T>> bySender = new HashMap<>();

    /** Keeps a new preview for the sender, replacing any earlier one of any kind; drops run-out ones. */
    public synchronized void put(String sender, String kind, T action, long nowMillis) {
        bySender.values().removeIf(e -> expired(e, nowMillis));
        bySender.put(sender, new Entry<>(kind, action, nowMillis));
    }

    /** Hands over the sender's preview of that kind; a preview of another kind is left waiting. */
    public synchronized Taken<T> take(String sender, String kind, long nowMillis) {
        Entry<T> e = bySender.get(sender);
        dropRunOut(sender, nowMillis);
        if (e == null || !e.kind().equals(kind)) {
            return new Taken<>(Status.NONE, null);
        }
        bySender.remove(sender);
        return expired(e, nowMillis) ? new Taken<>(Status.EXPIRED, null) : new Taken<>(Status.FOUND, e.action());
    }

    /** Forgets the sender's waiting preview of that kind; false when none was waiting. */
    public synchronized boolean cancel(String sender, String kind, long nowMillis) {
        Entry<T> e = bySender.get(sender);
        dropRunOut(sender, nowMillis);
        if (e == null || !e.kind().equals(kind)) {
            return false;
        }
        bySender.remove(sender);
        return !expired(e, nowMillis);
    }

    /** Forgets the sender's waiting preview of any kind. */
    public synchronized void forget(String sender) {
        bySender.remove(sender);
    }

    synchronized int size() {
        return bySender.size();
    }

    /** Drops other senders' run-out previews (the sender's own is handled by the caller). */
    private void dropRunOut(String sender, long nowMillis) {
        bySender.entrySet().removeIf(en -> !en.getKey().equals(sender) && expired(en.getValue(), nowMillis));
    }

    public synchronized void clear() {
        bySender.clear();
    }

    private static boolean expired(Entry<?> e, long nowMillis) {
        return nowMillis - e.createdMillis() > EXPIRE_MILLIS;
    }
}
