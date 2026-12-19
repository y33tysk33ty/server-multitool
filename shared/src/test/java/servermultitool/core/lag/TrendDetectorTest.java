package servermultitool.core.lag;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Random;
import org.junit.jupiter.api.Test;

class TrendDetectorTest {
    private static final LagSettings D = LagSettings.defaults();

    /** One 10 s bucket per entry of 30 per 5-minute average. */
    private List<TickHealth.Bucket> buckets(double... fiveMinuteTps) {
        List<TickHealth.Bucket> out = new ArrayList<>();
        long start = 0;
        for (double tps : fiveMinuteTps) {
            for (int i = 0; i < 30; i++) {
                out.add(new TickHealth.Bucket(start, (int) Math.round(tps * 10), 50, 60));
                start += 10_000;
            }
        }
        return out;
    }

    /** 20 TPS buckets with the given 5-minute average tick times. */
    private List<TickHealth.Bucket> msptSteps(double... fiveMinuteMspt) {
        List<TickHealth.Bucket> out = new ArrayList<>();
        long start = 0;
        for (double mspt : fiveMinuteMspt) {
            for (int i = 0; i < 30; i++) {
                out.add(new TickHealth.Bucket(start, 200, mspt, mspt + 5));
                start += 10_000;
            }
        }
        return out;
    }

    private static Optional<TrendDetector.Trend> detect(List<TickHealth.Bucket> b, int window) {
        return TrendDetector.detect(b, window, D.trendDropTps(), D.trendRiseMspt(), D.trendMinMspt());
    }

    @Test
    void slowSlideFires() {
        Optional<TrendDetector.Trend> t = detect(buckets(19.8, 19.0, 18.1, 17.5, 17.0, 16.4), 30);
        assertTrue(t.isPresent());
        assertEquals(TrendDetector.Measure.TPS, t.get().measure());
        assertEquals(19.8, t.get().from(), 1e-9);
        assertEquals(16.4, t.get().to(), 1e-9);
        assertEquals(30, t.get().minutes());
    }

    @Test
    void wobbleDoesNotFire() {
        assertTrue(detect(buckets(19.2, 20, 19.3, 20, 19.4, 19.9), 30).isEmpty());
    }

    @Test
    void notEnoughHistoryDoesNotFire() {
        assertTrue(detect(buckets(19.8, 18.5, 17.0, 15.0), 30).isEmpty());
    }

    @Test
    void dropButMostlyRisingDoesNotFire() {
        assertTrue(detect(buckets(19.9, 16, 16.5, 16.8, 16.9, 16.5), 30).isEmpty());
    }

    @Test
    void smallDropDoesNotFire() {
        assertTrue(detect(buckets(19.8, 19.6, 19.4, 19.2, 19.0, 18.8), 30).isEmpty());
    }

    @Test
    void longerHistoryUsesOnlyTheLastWindow() {
        List<TickHealth.Bucket> b = buckets(20, 20, 19.8, 19.0, 18.1, 17.5, 17.0, 16.4);
        assertTrue(detect(b, 30).isPresent());
    }

    @Test
    void fourHourWindowCanFire() {
        double[] tps = new double[48];
        for (int i = 0; i < 48; i++) {
            tps[i] = 19.8 - i * 0.1;
        }
        Optional<TrendDetector.Trend> t = detect(buckets(tps), 240);
        assertTrue(t.isPresent());
        assertEquals(240, t.get().minutes());
    }

    @Test
    void risingTickTimeFiresWhileTpsStaysAtTwenty() {
        Optional<TrendDetector.Trend> t = detect(msptSteps(5, 10, 16, 22, 27, 33), 30);
        assertTrue(t.isPresent());
        assertEquals(TrendDetector.Measure.MSPT, t.get().measure());
        assertEquals(5, t.get().from(), 1e-9);
        assertEquals(33, t.get().to(), 1e-9);
        assertEquals(30, t.get().minutes());
    }

    @Test
    void healthyServerGettingABitSlowerDoesNotFire() {
        // rises by more than the trend amount relative to nothing, but stays far below the minimum
        assertTrue(detect(msptSteps(1, 1.5, 2, 2.5, 3, 4), 30).isEmpty());
        assertTrue(TrendDetector.detect(msptSteps(1, 4, 7, 10, 13, 17), 30, 3.0, 15.0, 20.0).isEmpty());
    }

    @Test
    void tickTimeRiseBelowTheSetAmountDoesNotFire() {
        assertTrue(detect(msptSteps(20, 22, 24, 26, 28, 30), 30).isEmpty());
    }

    @Test
    void tickTimeRiseThatMostlyFellDoesNotFire() {
        assertTrue(detect(msptSteps(5, 40, 38, 36, 34, 30), 30).isEmpty());
    }

    @Test
    void tickTimeRiseUsesAShorterHistoryOfAtLeastHalfTheWindow() {
        Optional<TrendDetector.Trend> t = detect(msptSteps(5, 16, 27), 30);
        assertTrue(t.isPresent());
        assertEquals(15, t.get().minutes());
        assertTrue(detect(msptSteps(5, 27), 30).isEmpty());
    }

    @Test
    void flatNoisyServerNeverFires() {
        Random r = new Random(42);
        List<TickHealth.Bucket> out = new ArrayList<>();
        for (int i = 0; i < 6 * 60 * 4; i++) { // 4 hours of 10 s buckets
            double mspt = 3 + r.nextDouble() * 5;
            out.add(new TickHealth.Bucket(i * 10_000L, 200, mspt, mspt + r.nextDouble() * 20));
            for (int window : new int[] {10, 30, 60, 240}) {
                assertTrue(detect(out, window).isEmpty(), "fired at bucket " + i + " window " + window);
            }
        }
    }

    @Test
    void busyButSteadyServerNeverFires() {
        Random r = new Random(7);
        List<TickHealth.Bucket> out = new ArrayList<>();
        for (int i = 0; i < 6 * 60 * 2; i++) {
            double mspt = 30 + (r.nextDouble() - 0.5) * 16;
            out.add(new TickHealth.Bucket(i * 10_000L, 200, mspt, mspt + 10));
            assertTrue(detect(out, 30).isEmpty(), "fired at bucket " + i);
        }
    }
}
