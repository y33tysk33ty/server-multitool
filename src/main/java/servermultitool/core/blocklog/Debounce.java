package servermultitool.core.blocklog;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** Lets each player through at most once per gap; calls in between are turned away and do not restart the gap. */
public final class Debounce {
    private final long gapMillis;
    private final Map<UUID, Long> lastAllowed = new ConcurrentHashMap<>();

    public Debounce(long gapMillis) {
        this.gapMillis = gapMillis;
    }

    public boolean allow(UUID player, long nowMillis) {
        boolean[] allowed = {false};
        lastAllowed.compute(player, (k, last) -> {
            if (last == null || nowMillis - last >= gapMillis) {
                allowed[0] = true;
                return nowMillis;
            }
            return last;
        });
        return allowed[0];
    }

    public void forget(UUID player) {
        lastAllowed.remove(player);
    }

    public void clear() {
        lastAllowed.clear();
    }
}
