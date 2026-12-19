package servermultitool.core.lag;

import java.util.List;
import java.util.Optional;

/**
 * Spots a slow build-up over a window of 10-second buckets, in 5-minute steps. Two ways to fire:
 * <ul>
 * <li><b>tick time</b>: the average tick time per step rose by at least {@code riseMspt}, most steps went up, and the
 * last step is at least {@code minMspt}. This sees a build-up while the server still keeps 20 TPS (it only loses TPS
 * once ticks take over 50 ms, the same moment the sustained trigger fires). It may use a shorter history than the
 * window, down to half of it, so a server that started a little while ago still gets an early warning;</li>
 * <li><b>TPS</b>: TPS fell by at least {@code dropTps} over the whole window with most steps down.</li>
 * </ul>
 */
public final class TrendDetector {
    private static final long MINUTE = 60_000L;
    private static final long BUCKET = 10_000L;
    private static final double MOSTLY = 0.6;

    /** What moved. */
    public enum Measure { MSPT, TPS }

    /** {@code from}/{@code to} are ms per tick for {@link Measure#MSPT}, ticks per second for {@link Measure#TPS}. */
    public record Trend(Measure measure, double from, double to, int minutes) {}

    private TrendDetector() {}

    public static Optional<Trend> detect(List<TickHealth.Bucket> buckets, LagSettings s) {
        LagLimits limits = LagLimits.of(s, rate(buckets));
        return detect(buckets, s.trendWindowMinutes(), limits.trendDropTps(), limits.trendRiseMspt(),
                limits.trendMinMspt());
    }

    /** The buckets all share one rate: a change of rate drops the earlier ones. */
    private static double rate(List<TickHealth.Bucket> buckets) {
        return buckets.isEmpty() ? TickPace.NORMAL_RATE : buckets.get(buckets.size() - 1).rate();
    }

    public static Optional<Trend> detect(List<TickHealth.Bucket> buckets, int windowMinutes, double dropTps,
                                         double riseMspt, double minMspt) {
        int parts = windowMinutes / 5;
        if (parts < 2 || buckets.isEmpty()) {
            return Optional.empty();
        }
        Optional<Trend> slower = slowerTicks(buckets, windowMinutes, parts, riseMspt, minMspt);
        return slower.isPresent() ? slower : fewerTicks(buckets, windowMinutes, parts, dropTps);
    }

    private static Optional<Trend> slowerTicks(List<TickHealth.Bucket> buckets, int windowMinutes, int parts,
                                               double riseMspt, double minMspt) {
        long end = buckets.get(buckets.size() - 1).startMillis() + BUCKET;
        long partMillis = windowMinutes * MINUTE / parts;
        long history = end - buckets.get(0).startMillis();
        int steps = (int) Math.min(parts, history / partMillis);
        if (steps < Math.max(2, (parts + 1) / 2)) {
            return Optional.empty();
        }
        long start = end - steps * partMillis;
        double[] weighted = new double[steps];
        long[] ticks = new long[steps];
        for (TickHealth.Bucket b : buckets) {
            if (b.startMillis() < start) {
                continue;
            }
            int p = (int) Math.min(steps - 1, (b.startMillis() - start) / partMillis);
            weighted[p] += b.avgMspt() * b.ticks();
            ticks[p] += b.ticks();
        }
        double[] avg = new double[steps];
        for (int i = 0; i < steps; i++) {
            if (ticks[i] == 0) {
                return Optional.empty(); // a whole step without ticks: a stall, left to the TPS rule
            }
            avg[i] = weighted[i] / ticks[i];
        }
        int up = 0;
        for (int i = 1; i < steps; i++) {
            if (avg[i] > avg[i - 1]) {
                up++;
            }
        }
        double first = avg[0];
        double last = avg[steps - 1];
        if (last - first >= riseMspt && mostly(up, steps) && last >= minMspt) {
            return Optional.of(new Trend(Measure.MSPT, first, last, (int) (steps * partMillis / MINUTE)));
        }
        return Optional.empty();
    }

    private static Optional<Trend> fewerTicks(List<TickHealth.Bucket> buckets, int windowMinutes, int parts,
                                              double dropTps) {
        long end = buckets.get(buckets.size() - 1).startMillis() + BUCKET;
        long windowStart = end - windowMinutes * MINUTE;
        if (buckets.get(0).startMillis() > windowStart) {
            return Optional.empty(); // not enough history yet
        }
        double[] sum = new double[parts];
        int[] count = new int[parts];
        long partMillis = windowMinutes * MINUTE / parts;
        for (TickHealth.Bucket b : buckets) {
            if (b.startMillis() < windowStart) {
                continue;
            }
            int p = (int) Math.min(parts - 1, (b.startMillis() - windowStart) / partMillis);
            sum[p] += b.tps();
            count[p]++;
        }
        double[] avg = new double[parts];
        for (int i = 0; i < parts; i++) {
            if (count[i] == 0) {
                return Optional.empty();
            }
            avg[i] = sum[i] / count[i];
        }
        double first = avg[0];
        double last = avg[parts - 1];
        int down = 0;
        for (int i = 1; i < parts; i++) {
            if (avg[i] < avg[i - 1]) {
                down++;
            }
        }
        if (first - last >= dropTps && mostly(down, parts) && last < rate(buckets) * 0.975) {
            return Optional.of(new Trend(Measure.TPS, first, last, windowMinutes));
        }
        return Optional.empty();
    }

    private static boolean mostly(int moved, int steps) {
        return moved >= MOSTLY * (steps - 1) - 1e-9;
    }
}
