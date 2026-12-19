package servermultitool.core.lag;

import java.time.Clock;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;

/**
 * Rolling record of how the server ticks. Server thread writes ({@link #recordTick}); keeps 10-second buckets for
 * the history period and per-second tick-time averages for the last 300 seconds.
 */
public final class TickHealth {
    /** Long enough for the largest trend window (240 minutes) plus a margin. */
    public static final Duration DEFAULT_HISTORY = Duration.ofMinutes(250);
    private static final long BUCKET_MILLIS = 10_000;
    private static final int SECONDS_KEPT = 305;
    private static final long PARTIAL_FIRST_MILLIS = 1_000;
    public static final int MAX_SECONDS = 300;

    /** One finished 10-second bucket; {@code rate} is the TPS the server was told to run at. */
    public record Bucket(long startMillis, int ticks, double avgMspt, double maxMspt, double rate) {
        public Bucket(long startMillis, int ticks, double avgMspt, double maxMspt) {
            this(startMillis, ticks, avgMspt, maxMspt, TickPace.NORMAL_RATE);
        }

        public double tps() {
            return Math.min(rate, ticks / 10.0);
        }
    }

    private final Clock clock;
    private final int maxBuckets;
    private final ArrayDeque<Bucket> buckets = new ArrayDeque<>();

    private long curStart = Long.MIN_VALUE;
    private int curTicks;
    private double curSumMs;
    private double curMaxMs;
    /** True while the first bucket began a second or more before the first tick; it is then not kept. */
    private boolean dropFirstBucket;

    private final long[] secId = new long[SECONDS_KEPT];
    private final double[] secSumMs = new double[SECONDS_KEPT];
    private final int[] secTicks = new int[SECONDS_KEPT];
    private TickPace pace = TickPace.NORMAL;

    public TickHealth(Clock clock) {
        this(clock, DEFAULT_HISTORY);
    }

    public TickHealth(Clock clock, Duration history) {
        this.clock = clock;
        this.maxBuckets = (int) Math.max(1, history.toMillis() / BUCKET_MILLIS);
        java.util.Arrays.fill(secId, Long.MIN_VALUE);
    }

    /**
     * The speed the server is told to run at, set before each {@link #recordTick}. Any change drops what was recorded,
     * since it was measured against another speed; nothing is recorded while paused.
     */
    public void pace(TickPace next) {
        if (next.equals(pace)) {
            return;
        }
        pace = next;
        buckets.clear();
        curStart = Long.MIN_VALUE;
        curTicks = 0;
        curSumMs = 0;
        curMaxMs = 0;
        dropFirstBucket = false;
        java.util.Arrays.fill(secId, Long.MIN_VALUE);
    }

    /** The TPS the server is told to run at. */
    public double rate() {
        return pace.rate();
    }

    public void recordTick(long tickNanos) {
        if (pace.paused()) {
            return;
        }
        long now = clock.millis();
        double ms = tickNanos / 1_000_000.0;

        long start = Math.floorDiv(now, BUCKET_MILLIS) * BUCKET_MILLIS;
        if (curStart == Long.MIN_VALUE) {
            curStart = start;
            // watching began partway into this bucket: its tick count would read as a false low TPS
            dropFirstBucket = now - start >= PARTIAL_FIRST_MILLIS;
        } else if (start != curStart) {
            finishBucket();
            // Seconds with no tick at all count as empty buckets (a stall), up to the history length.
            long first = Math.max(curStart + BUCKET_MILLIS, start - (long) maxBuckets * BUCKET_MILLIS);
            for (long s = first; s < start; s += BUCKET_MILLIS) {
                add(new Bucket(s, 0, 0, 0, pace.rate()));
            }
            curStart = start;
        }
        curTicks++;
        curSumMs += ms;
        curMaxMs = Math.max(curMaxMs, ms);

        // A tick covers [now - duration, now]; credit it to every second it touches, so a tick longer than a
        // second still counts for the seconds in between.
        long lastSec = Math.floorDiv(now, 1000L);
        long firstSec = Math.max(Math.floorDiv(now - tickNanos / 1_000_000L, 1000L), lastSec - (SECONDS_KEPT - 1));
        for (long sec = firstSec; sec <= lastSec; sec++) {
            int i = (int) Math.floorMod(sec, (long) SECONDS_KEPT);
            if (secId[i] != sec) {
                secId[i] = sec;
                secSumMs[i] = 0;
                secTicks[i] = 0;
            }
            secSumMs[i] += ms;
            secTicks[i]++;
        }
    }

    private void finishBucket() {
        if (dropFirstBucket) {
            dropFirstBucket = false;
        } else if (curTicks > 0) {
            add(new Bucket(curStart, curTicks, curSumMs / curTicks, curMaxMs, pace.rate()));
        } else {
            add(new Bucket(curStart, 0, 0, 0, pace.rate()));
        }
        curTicks = 0;
        curSumMs = 0;
        curMaxMs = 0;
    }

    private void add(Bucket b) {
        buckets.addLast(b);
        while (buckets.size() > maxBuckets) {
            buckets.removeFirst();
        }
    }

    /** Finished buckets, oldest first. */
    public List<Bucket> buckets() {
        return new ArrayList<>(buckets);
    }

    /** TPS of the last finished bucket; the full rate when there is none yet. */
    public double currentTps() {
        return buckets.isEmpty() ? pace.rate() : buckets.peekLast().tps();
    }

    /** Average tick time of the last finished second that had ticks; 0 when there is none. */
    public double currentMspt() {
        long nowSec = Math.floorDiv(clock.millis(), 1000L);
        for (int k = 1; k <= MAX_SECONDS; k++) {
            int i = (int) Math.floorMod(nowSec - k, (long) SECONDS_KEPT);
            if (secId[i] == nowSec - k && secTicks[i] > 0) {
                return secSumMs[i] / secTicks[i];
            }
        }
        return 0;
    }

    /**
     * True when each of the last {@code seconds} finished seconds averaged more than {@code msptThreshold} ms per
     * tick. A second no tick touched does not count as over.
     */
    public boolean sustainedOver(double msptThreshold, int seconds) {
        if (seconds < 1 || seconds > MAX_SECONDS) {
            throw new IllegalArgumentException("seconds must be 1-" + MAX_SECONDS);
        }
        long nowSec = Math.floorDiv(clock.millis(), 1000L);
        for (int k = 1; k <= seconds; k++) {
            long sec = nowSec - k;
            int i = (int) Math.floorMod(sec, (long) SECONDS_KEPT);
            if (secId[i] != sec || secTicks[i] == 0 || secSumMs[i] / secTicks[i] <= msptThreshold) {
                return false;
            }
        }
        return true;
    }
}
