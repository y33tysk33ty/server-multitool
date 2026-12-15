package servermultitool.core.alert;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import servermultitool.testutil.TestClock;

class AlertServiceFlushTest {
    private interface FlushBehavior {
        boolean flush(Duration limit) throws Exception;
    }

    private record FlushSink(Channel channel, FlushBehavior behavior) implements AlertSink {
        @Override
        public void deliver(Alert alert) {
        }

        @Override
        public boolean flush(Duration limit) {
            try {
                return behavior.flush(limit);
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        }
    }

    private static AlertService service(AlertSink... sinks) {
        Map<Channel, ChannelSettings> m = new EnumMap<>(Channel.class);
        for (Channel c : Channel.values()) {
            m.put(c, new ChannelSettings(true, Severity.INFO, Map.of()));
        }
        return new AlertService(m, List.of(sinks), new AlertDeduper(new TestClock(), Duration.ofSeconds(300)),
                s -> {
                });
    }

    @Test
    void returnsTrueWhenQueueDrains() {
        AlertSink sink = new FlushSink(Channel.DISCORD, limit -> {
            Thread.sleep(50);
            return true;
        });
        long start = System.nanoTime();
        boolean done = service(sink).flush(Duration.ofSeconds(1));
        long ms = (System.nanoTime() - start) / 1_000_000;
        assertTrue(done);
        assertTrue(ms < 1000, "took " + ms + " ms");
    }

    @Test
    void returnsAtLimitWhenSinkHangs() {
        AlertSink sink = new FlushSink(Channel.DISCORD, limit -> {
            Thread.sleep(limit.toMillis()); // honours the limit it is given, then reports "not done"
            return false;
        });
        long start = System.nanoTime();
        boolean done = service(sink).flush(Duration.ofMillis(200));
        long ms = (System.nanoTime() - start) / 1_000_000;
        assertFalse(done);
        assertTrue(ms < 400, "took " + ms + " ms");
    }

    @Test
    void sharesOneLimitAcrossSinks() {
        FlushBehavior hang = limit -> {
            Thread.sleep(limit.toMillis());
            return false;
        };
        long start = System.nanoTime();
        boolean done = service(new FlushSink(Channel.DISCORD, hang), new FlushSink(Channel.IN_GAME, hang))
                .flush(Duration.ofMillis(200));
        long ms = (System.nanoTime() - start) / 1_000_000;
        assertFalse(done);
        assertTrue(ms < 400, "took " + ms + " ms");
    }

    @Test
    void neverThrowsWhenSinkThrows() {
        AlertSink bad = new FlushSink(Channel.DISCORD, limit -> {
            throw new IllegalStateException("boom");
        });
        AlertSink good = new FlushSink(Channel.LOG, limit -> true);
        assertDoesNotThrow(() -> service(bad, good).flush(Duration.ofMillis(100)));
        assertFalse(service(bad, good).flush(Duration.ofMillis(100)));
    }

    @Test
    void sinksWithoutFlushCountAsDone() {
        AlertSink plain = new AlertSink() {
            @Override
            public Channel channel() {
                return Channel.LOG;
            }

            @Override
            public void deliver(Alert alert) {
            }
        };
        assertTrue(service(plain).flush(Duration.ofMillis(100)));
    }
}
