package servermultitool.core.lag;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.Map;
import org.junit.jupiter.api.Test;

class TickEventSplitTest {
    private static Subject handler(String mod) {
        return new Subject(Subject.Kind.MOD_HANDLER, mod, mod, "", 0, 0, 0);
    }

    private static long sum(Map<Subject, Long> m) {
        return m.values().stream().mapToLong(Long::longValue).sum();
    }

    @Test
    void allAttributedSplitsByShare() {
        Map<Subject, Long> r = TickEventSplit.split(1000, Map.of("a", 3, "b", 1), 0);
        assertEquals(750L, r.get(handler("a")));
        assertEquals(250L, r.get(handler("b")));
        assertEquals(2, r.size());
    }

    @Test
    void partlyUnattributedKeepsShareAsNotSplit() {
        Map<Subject, Long> r = TickEventSplit.split(1000, Map.of("a", 10), 90);
        assertEquals(100L, r.get(handler("a")));
        assertEquals(900L, r.get(TickEventSplit.unsplitSubject()));
        assertEquals(1000L, sum(r));
    }

    @Test
    void roundingLeftoverKeepsTotal() {
        Map<Subject, Long> r = TickEventSplit.split(1000, Map.of("a", 1, "b", 1, "c", 1), 0);
        assertEquals(1000L, sum(r));
    }

    @Test
    void zeroSamplesAllNotSplit() {
        Map<Subject, Long> r = TickEventSplit.split(1000, Map.of(), 0);
        assertEquals(Map.of(TickEventSplit.unsplitSubject(), 1000L), r);
        assertEquals(Map.of(), TickEventSplit.split(0, Map.of("a", 1), 0));
    }
}
