package servermultitool.core.lag;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

class BudgetedCursorTest {
    /** A fake nano clock that moves forward by {@code step} for every item processed. */
    private long nanos;
    private final List<Integer> seen = new ArrayList<>();

    private static List<Integer> items(int n) {
        return IntStream.range(0, n).boxed().toList();
    }

    private void process(Integer i, long step) {
        seen.add(i);
        nanos += step;
    }

    @Test
    void stopsWhenBudgetUsed() {
        BudgetedCursor<Integer> c = new BudgetedCursor<>(items(10_000));
        // each item costs 1 µs, budget 2 ms: stops at the first clock check after 2000 items
        boolean done = c.run(i -> process(i, 1_000), () -> nanos, 2_000_000L);
        assertFalse(done);
        assertEquals(2048, seen.size(), "clock is checked every " + BudgetedCursor.CHECK_EVERY + " items");
        assertEquals(2048, c.position());
    }

    @Test
    void doesNothingWhenBudgetAlreadyUsed() {
        BudgetedCursor<Integer> c = new BudgetedCursor<>(items(10));
        nanos = 5_000_000L;
        assertFalse(c.run(i -> process(i, 1), () -> nanos, 2_000_000L));
        assertTrue(seen.isEmpty());
    }

    @Test
    void resumesWhereItStopped() {
        BudgetedCursor<Integer> c = new BudgetedCursor<>(items(3_000));
        c.run(i -> process(i, 1_000), () -> nanos, 2_000_000L);
        int first = seen.size();
        nanos = 0;
        c.run(i -> process(i, 1_000), () -> nanos, 2_000_000L);
        assertEquals(items(3_000), seen, "every item once, in order");
        assertTrue(first < 3_000);
    }

    @Test
    void finishesAcrossTicks() {
        BudgetedCursor<Integer> c = new BudgetedCursor<>(items(10_000));
        int ticks = 0;
        boolean done = false;
        while (!done) {
            nanos = 0;
            done = c.run(i -> process(i, 1_000), () -> nanos, 2_000_000L);
            ticks++;
        }
        assertEquals(5, ticks);
        assertEquals(10_000, seen.size());
        assertTrue(c.isDone());
        assertTrue(c.run(i -> process(i, 1_000), () -> nanos, 2_000_000L), "a finished cursor stays done");
    }

    @Test
    void customCheckIntervalStopsSooner() {
        BudgetedCursor<Integer> c = new BudgetedCursor<>(items(10_000), 32);
        assertFalse(c.run(i -> process(i, 1_000), () -> nanos, 2_000_000L));
        assertEquals(2016, seen.size());
    }

    @Test
    void emptyListIsDoneAtOnce() {
        assertTrue(new BudgetedCursor<Integer>(List.of()).run(i -> process(i, 1), () -> nanos, 0L));
    }
}
