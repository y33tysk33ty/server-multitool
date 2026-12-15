package servermultitool.core.lag;

import java.util.EnumSet;
import java.util.List;
import java.util.Set;

/** Tells Java memory trouble apart from memory growing outside Java. */
public final class MemoryClassifier {
    static final double HEAP_FULL = 0.90;
    static final double GC_SHARE = 0.10;
    static final long RSS_MIN_GROWTH = 512L * 1024 * 1024;
    static final double RSS_MIN_GROWTH_RATIO = 0.20;
    static final double COMMITTED_MAX_GROWTH_RATIO = 0.10;

    private MemoryClassifier() {}

    /** @param window snapshots, oldest first */
    public static Set<MemoryFinding> classify(List<Snapshot> window) {
        Set<MemoryFinding> out = EnumSet.noneOf(MemoryFinding.class);
        if (window.isEmpty()) {
            return EnumSet.of(MemoryFinding.NONE);
        }
        Snapshot oldest = window.get(0);
        Snapshot newest = window.get(window.size() - 1);

        if (window.size() >= 2 && javaPressure(window.get(window.size() - 2), newest)) {
            out.add(MemoryFinding.JAVA_MEMORY_PRESSURE);
        }

        boolean allMeasured = window.stream().allMatch(s -> s.memory().processResidentBytes().isPresent());
        if (!allMeasured) {
            out.add(MemoryFinding.OUTSIDE_JAVA_NOT_MEASURED);
        } else if (outsideGrowth(oldest.memory(), newest.memory())) {
            out.add(MemoryFinding.OUTSIDE_JAVA_GROWTH);
        }

        return out.isEmpty() ? EnumSet.of(MemoryFinding.NONE) : out;
    }

    private static boolean javaPressure(Snapshot previous, Snapshot newest) {
        MemoryReading now = newest.memory();
        if (now.heapMax() <= 0 || (double) now.heapUsed() / now.heapMax() < HEAP_FULL) {
            return false;
        }
        long wall = newest.timeMillis() - previous.timeMillis();
        long gc = now.gcMillisTotal() - previous.memory().gcMillisTotal();
        return wall > 0 && gc >= wall * GC_SHARE;
    }

    private static boolean outsideGrowth(MemoryReading oldest, MemoryReading newest) {
        long from = oldest.processResidentBytes().orElseThrow();
        long to = newest.processResidentBytes().orElseThrow();
        long grew = to - from;
        if (grew < RSS_MIN_GROWTH || grew < from * RSS_MIN_GROWTH_RATIO) {
            return false;
        }
        long committedGrew = newest.heapCommitted() - oldest.heapCommitted();
        return committedGrew < oldest.heapCommitted() * COMMITTED_MAX_GROWTH_RATIO;
    }
}
