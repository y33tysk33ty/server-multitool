package servermultitool.core.blocklog;

import java.util.Collections;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/** Works out what changed in a container: per-item totals before and after, and the difference. */
public final class ContainerDiff {
    private ContainerDiff() {}

    /**
     * Per item (an id, or an id with its details), {@code after - before}. Items that did not change
     * are left out. The result is unmodifiable and sorted by item.
     */
    public static <K extends Comparable<? super K>> Map<K, Integer> between(
            Map<K, Integer> before, Map<K, Integer> after) {
        Set<K> ids = new TreeSet<>(before.keySet());
        ids.addAll(after.keySet());
        Map<K, Integer> diff = new TreeMap<>();
        for (K id : ids) {
            int delta = after.getOrDefault(id, 0) - before.getOrDefault(id, 0);
            if (delta != 0) {
                diff.put(id, delta);
            }
        }
        return Collections.unmodifiableMap(diff);
    }
}
