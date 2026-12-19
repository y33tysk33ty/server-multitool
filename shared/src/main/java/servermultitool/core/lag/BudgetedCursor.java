package servermultitool.core.lag;

import java.util.List;
import java.util.function.Consumer;
import java.util.function.LongSupplier;

/**
 * Walks a list a slice at a time: each {@link #run} call handles items until the list is done or the clock passes
 * the deadline. The clock is read before the first item and then every {@link #CHECK_EVERY} items, so a run that
 * starts with the budget already used does nothing. The next run picks up where the last one stopped.
 */
public final class BudgetedCursor<T> {
    public static final int CHECK_EVERY = 256;

    private final List<T> items;
    private final int checkEvery;
    private int next;

    /** {@code items} should be a copy the caller owns; it is not copied again. */
    public BudgetedCursor(List<T> items) {
        this(items, CHECK_EVERY);
    }

    /** As above, reading the clock every {@code checkEvery} items (for items that cost more each). */
    public BudgetedCursor(List<T> items, int checkEvery) {
        if (checkEvery < 1) {
            throw new IllegalArgumentException("checkEvery must be at least 1");
        }
        this.items = items;
        this.checkEvery = checkEvery;
    }

    /** Handles items until done (true) or until {@code nanoClock} reaches {@code deadlineNanos} (false). */
    public boolean run(Consumer<? super T> action, LongSupplier nanoClock, long deadlineNanos) {
        int handled = 0;
        while (next < items.size()) {
            if (handled % checkEvery == 0 && nanoClock.getAsLong() >= deadlineNanos) {
                return false;
            }
            action.accept(items.get(next++));
            handled++;
        }
        return true;
    }

    public int position() {
        return next;
    }

    public boolean isDone() {
        return next >= items.size();
    }
}
