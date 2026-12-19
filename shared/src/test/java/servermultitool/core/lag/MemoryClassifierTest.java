package servermultitool.core.lag;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import java.util.Map;
import java.util.OptionalLong;
import java.util.Set;
import org.junit.jupiter.api.Test;

class MemoryClassifierTest {
    private static final long GIB = 1024L * 1024 * 1024;

    private static Snapshot snap(long t, long used, long committed, long max, long gc, OptionalLong rss) {
        return new Snapshot(t, Map.of(), Map.of(), Map.of(), Map.of(), new MemoryReading(used, committed, max, gc, rss));
    }

    @Test
    void javaPressure() {
        List<Snapshot> w = List.of(
                snap(0, 8 * GIB, 8 * GIB, 8 * GIB, 0, OptionalLong.of(9 * GIB)),
                snap(60_000, 7_900_000_000L, 8 * GIB, 8 * GIB, 12_000, OptionalLong.of(9 * GIB)));
        assertEquals(Set.of(MemoryFinding.JAVA_MEMORY_PRESSURE), MemoryClassifier.classify(w));
    }

    @Test
    void highHeapWithLittleGcIsNotPressure() {
        List<Snapshot> w = List.of(
                snap(0, 8 * GIB, 8 * GIB, 8 * GIB, 0, OptionalLong.of(9 * GIB)),
                snap(60_000, 7_900_000_000L, 8 * GIB, 8 * GIB, 1_000, OptionalLong.of(9 * GIB)));
        assertEquals(Set.of(MemoryFinding.NONE), MemoryClassifier.classify(w));
    }

    @Test
    void outsideJavaGrowth() {
        List<Snapshot> w = List.of(
                snap(0, 2 * GIB, 4 * GIB, 8 * GIB, 0, OptionalLong.of(4 * GIB)),
                snap(30 * 60_000L, 2 * GIB, 4 * GIB, 8 * GIB, 0, OptionalLong.of(5 * GIB)),
                snap(60 * 60_000L, 2 * GIB, 4 * GIB, 8 * GIB, 0, OptionalLong.of(5 * GIB + GIB / 2)));
        assertEquals(Set.of(MemoryFinding.OUTSIDE_JAVA_GROWTH), MemoryClassifier.classify(w));
    }

    @Test
    void notMeasuredWhenRssMissing() {
        List<Snapshot> w = List.of(
                snap(0, 2 * GIB, 4 * GIB, 8 * GIB, 0, OptionalLong.empty()),
                snap(60_000, 2 * GIB, 4 * GIB, 8 * GIB, 0, OptionalLong.empty()));
        assertEquals(Set.of(MemoryFinding.OUTSIDE_JAVA_NOT_MEASURED), MemoryClassifier.classify(w));
    }

    @Test
    void healthyIsNone() {
        List<Snapshot> w = List.of(
                snap(0, 2 * GIB, 4 * GIB, 8 * GIB, 0, OptionalLong.of(5 * GIB)),
                snap(60_000, 2 * GIB, 4 * GIB, 8 * GIB, 100, OptionalLong.of(5 * GIB)));
        assertEquals(Set.of(MemoryFinding.NONE), MemoryClassifier.classify(w));
    }
}
