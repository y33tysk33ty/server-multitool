package servermultitool.core.playtime;

import java.math.BigDecimal;
import java.util.Map;
import java.util.Optional;
import java.util.function.Predicate;

/** The salary rules. */
public final class SalaryPlanner {
    private SalaryPlanner() {
    }

    /** The new pay clock, and how many paychecks are due now. */
    public record Step(long paidUpTo, long paychecks) {
    }

    /** Who gets what: the rank the amount comes from, and the amount per paycheck. */
    public record Pay(String rankId, BigDecimal amount) {
    }

    /**
     * One second of a player's pay clock. Their earned time went from {@code before} to {@code now}; it grows by more
     * than one second when held-back time is confirmed. {@code paidUpTo} is the time already paid for (-1: the clock
     * has not started, so it starts now, without back pay, also not for held-back time in {@code active}, the whole
     * active time). Progress of a whole period or more from before this
     * second was not earned under these settings (a shortened period, a clock that stood still), so it is dropped.
     */
    public static Step step(long before, long now, long active, long paidUpTo, long period) {
        if (paidUpTo < 0 || paidUpTo > active) {
            return new Step(active, 0);
        }
        if (now < paidUpTo) {
            return new Step(paidUpTo, 0); // held-back time from before the clock started
        }
        long progress = Math.max(0, before - paidUpTo) % period;
        long owed = now - Math.max(before, paidUpTo) + progress;
        return new Step(now - owed % period, owed / period);
    }

    /** The highest amount among the ranks the player has (ties: the rank listed first). Empty when nothing above 0. */
    public static Optional<Pay> amountFor(SalaryConfig c, Predicate<String> hasRank) {
        Pay best = null;
        for (Map.Entry<String, BigDecimal> e : c.amounts().entrySet()) {
            boolean better = best == null ? e.getValue().signum() > 0 : e.getValue().compareTo(best.amount()) > 0;
            if (better && hasRank.test(e.getKey())) {
                best = new Pay(e.getKey(), e.getValue());
            }
        }
        return Optional.ofNullable(best);
    }

    /** 10.50 → "10.5", without an exponent. */
    public static String plain(BigDecimal amount) {
        return amount.stripTrailingZeros().toPlainString();
    }

    /** Fills {amount} and {rank}; & colour codes become §. */
    public static String message(String template, String amount, String rankLabel) {
        return ColorCodes.apply(template).replace("{amount}", amount).replace("{rank}", rankLabel);
    }
}
