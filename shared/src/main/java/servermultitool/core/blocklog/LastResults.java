package servermultitool.core.blocklog;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

/** Each sender's last lookup result, kept for a while so they can page through it. Thread-safe. */
public final class LastResults {
    private final long keepMillis;
    private final Map<String, Kept> bySender = new HashMap<>();

    private record Kept(ResultPages pages, long storedMillis) {}

    public LastResults(long keepMillis) {
        this.keepMillis = keepMillis;
    }

    /** Replaces the sender's last result; drops results that have run out. */
    public synchronized void put(String sender, ResultPages pages, long nowMillis) {
        bySender.values().removeIf(k -> expired(k, nowMillis));
        bySender.put(sender, new Kept(pages, nowMillis));
    }

    /** The sender's last result, if it is not older than the keep time. */
    public synchronized Optional<ResultPages> get(String sender, long nowMillis) {
        Kept k = bySender.get(sender);
        if (k == null || expired(k, nowMillis)) {
            return Optional.empty();
        }
        return Optional.of(k.pages());
    }

    public synchronized void remove(String sender) {
        bySender.remove(sender);
    }

    public synchronized void clear() {
        bySender.clear();
    }

    synchronized int size() {
        return bySender.size();
    }

    private boolean expired(Kept k, long nowMillis) {
        return nowMillis - k.storedMillis() > keepMillis;
    }
}
