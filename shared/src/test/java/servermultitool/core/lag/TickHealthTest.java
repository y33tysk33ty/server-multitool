package servermultitool.core.lag;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import org.junit.jupiter.api.Test;
import servermultitool.testutil.TestClock;

class TickHealthTest {
    private final TestClock clock = new TestClock();

    /** Feeds {@code ticks} ticks spread evenly over {@code millis}. */
    private void feed(TickHealth h, int ticks, long millis, long tickNanos) {
        for (int i = 0; i < ticks; i++) {
            clock.advance(Duration.ofNanos(millis * 1_000_000L / ticks));
            h.recordTick(tickNanos);
        }
    }

    @Test
    void tpsCountsTicksPerBucket() {
        TickHealth h = new TickHealth(clock, Duration.ofHours(2));
        feed(h, 150, 10_000, 66_000_000L);
        feed(h, 1, 10, 50_000_000L); // first tick of the next bucket closes the first one
        assertEquals(15.0, h.currentTps(), 1e-9);

        TickHealth h2 = new TickHealth(clock, Duration.ofHours(2));
        feed(h2, 250, 10_000, 40_000_000L);
        feed(h2, 1, 10, 50_000_000L);
        assertEquals(20.0, h2.currentTps(), 1e-9);
    }

    @Test
    void firstBucketStartedMidwayIsDropped() {
        TickHealth h = new TickHealth(clock, Duration.ofHours(2));
        clock.advance(Duration.ofMillis(7_000)); // the server starts watching 7 s into a bucket
        feed(h, 60, 3_000, 40_000_000L); // a healthy 20 TPS for the rest of that bucket
        assertEquals(20.0, h.currentTps(), 1e-9, "no finished bucket yet");
        feed(h, 200, 10_000, 40_000_000L);
        feed(h, 1, 10, 40_000_000L);
        assertEquals(1, h.buckets().size(), "the partial first bucket is not kept");
        assertEquals(20.0, h.currentTps(), 1e-9);
    }

    @Test
    void historyIsBounded() {
        TickHealth h = new TickHealth(clock);
        feed(h, 6 * 3600 * 20, 6 * 3600 * 1000L, 50_000_000L);
        assertTrue(h.buckets().size() <= 1500, "buckets: " + h.buckets().size());
        assertTrue(h.buckets().size() >= 1499);
    }

    @Test
    void defaultHistoryKeepsFourHours() {
        TickHealth h = new TickHealth(clock);
        feed(h, 5 * 3600 * 20, 5 * 3600 * 1000L, 50_000_000L);
        assertTrue(h.buckets().size() >= 240 * 6, "buckets: " + h.buckets().size());
    }

    @Test
    void bucketsCarryAverageAndMaxMspt() {
        TickHealth h = new TickHealth(clock, Duration.ofHours(2));
        feed(h, 99, 9_990, 40_000_000L);
        feed(h, 1, 10, 140_000_000L);
        feed(h, 1, 10, 50_000_000L);
        TickHealth.Bucket b = h.buckets().get(0);
        assertEquals(140.0, b.maxMspt(), 1e-9);
        assertEquals(41.0, b.avgMspt(), 1e-9);
    }

    @Test
    void stalledServerLeavesEmptyBuckets() {
        TickHealth h = new TickHealth(clock, Duration.ofHours(2));
        feed(h, 200, 10_000, 50_000_000L);
        clock.advance(Duration.ofSeconds(30));
        h.recordTick(50_000_000L);
        assertEquals(0.0, h.currentTps(), 1e-9);
        assertEquals(4, h.buckets().size());
    }
}
