package servermultitool.core.alert;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import servermultitool.testutil.TestClock;

class AlertServiceTest {
    static final class FakeSink implements AlertSink {
        final Channel channel;
        final List<Alert> received = new ArrayList<>();
        boolean fail;
        Throwable throwOnDeliver;
        volatile boolean closed;

        FakeSink(Channel channel) {
            this.channel = channel;
        }

        @Override
        public Channel channel() {
            return channel;
        }

        @Override
        public void deliver(Alert alert) throws Exception {
            if (fail) {
                throw new IOException("boom");
            }
            if (throwOnDeliver instanceof Error e) {
                throw e;
            }
            received.add(alert);
        }

        @Override
        public void close() {
            closed = true;
        }
    }

    private final TestClock clock = new TestClock();
    private final List<String> warnings = new ArrayList<>();

    private static Alert alert(String module, Severity sev, String key) {
        return new Alert(module, sev, "t", "b", Optional.empty(), List.of(), Optional.empty(), key);
    }

    private static Map<Channel, ChannelSettings> settings(ChannelSettings inGame, ChannelSettings discord,
                                                          ChannelSettings log) {
        Map<Channel, ChannelSettings> m = new EnumMap<>(Channel.class);
        m.put(Channel.IN_GAME, inGame);
        m.put(Channel.DISCORD, discord);
        m.put(Channel.LOG, log);
        return m;
    }

    private static ChannelSettings on(Severity min) {
        return new ChannelSettings(true, min, Map.of());
    }

    private AlertService service(Map<Channel, ChannelSettings> s, List<AlertSink> sinks) {
        return new AlertService(s, sinks, new AlertDeduper(clock, Duration.ofSeconds(300)), warnings::add);
    }

    @Test
    void routesBySeverityPerChannel() {
        FakeSink game = new FakeSink(Channel.IN_GAME);
        FakeSink log = new FakeSink(Channel.LOG);
        AlertService svc = service(settings(on(Severity.WARNING), on(Severity.WARNING), on(Severity.INFO)),
                List.of(game, log));
        svc.send(alert("m", Severity.INFO, "k"));
        assertEquals(0, game.received.size());
        assertEquals(1, log.received.size());
    }

    @Test
    void moduleOverrideWins() {
        FakeSink discord = new FakeSink(Channel.DISCORD);
        ChannelSettings d = new ChannelSettings(true, Severity.WARNING, Map.of("lag_detective", Severity.CRITICAL));
        AlertService svc = service(settings(on(Severity.INFO), d, on(Severity.INFO)), List.of(discord));
        svc.send(alert("lag_detective", Severity.WARNING, "a"));
        assertEquals(0, discord.received.size());
        svc.send(alert("crash_detective", Severity.WARNING, "b"));
        assertEquals(1, discord.received.size());
    }

    @Test
    void disabledChannelGetsNothing() {
        FakeSink log = new FakeSink(Channel.LOG);
        AlertService svc = service(settings(on(Severity.INFO), on(Severity.INFO),
                new ChannelSettings(false, Severity.INFO, Map.of())), List.of(log));
        svc.send(alert("m", Severity.CRITICAL, "k"));
        assertEquals(0, log.received.size());
    }

    @Test
    void duplicateWithinCooldownDropped() {
        FakeSink log = new FakeSink(Channel.LOG);
        AlertService svc = service(settings(on(Severity.INFO), on(Severity.INFO), on(Severity.INFO)), List.of(log));
        svc.send(alert("m", Severity.INFO, "same"));
        clock.advance(Duration.ofSeconds(299));
        svc.send(alert("m", Severity.INFO, "same"));
        assertEquals(1, log.received.size());
        clock.advance(Duration.ofSeconds(1));
        svc.send(alert("m", Severity.INFO, "same"));
        assertEquals(2, log.received.size());
    }

    @Test
    void sameDedupeKeyFromTwoModulesBothDelivered() {
        FakeSink log = new FakeSink(Channel.LOG);
        AlertService svc = service(settings(on(Severity.INFO), on(Severity.INFO), on(Severity.INFO)), List.of(log));
        svc.send(alert("a", Severity.INFO, "same"));
        svc.send(alert("b", Severity.INFO, "same"));
        svc.send(alert("a", Severity.INFO, "same"));
        assertEquals(2, log.received.size());
    }

    @Test
    void exposesSinksAndDeduper() {
        FakeSink log = new FakeSink(Channel.LOG);
        AlertDeduper deduper = new AlertDeduper(clock, Duration.ofSeconds(42));
        AlertService svc = new AlertService(settings(on(Severity.INFO), on(Severity.INFO), on(Severity.INFO)),
                List.of(log), deduper, warnings::add);
        assertEquals(List.of(log), svc.sinks());
        assertTrue(svc.deduper() == deduper);
        assertEquals(Duration.ofSeconds(42), deduper.cooldown());
    }

    @Test
    void sendForcedIgnoresDedupe() {
        FakeSink log = new FakeSink(Channel.LOG);
        AlertService svc = service(settings(on(Severity.INFO), on(Severity.INFO), on(Severity.INFO)), List.of(log));
        svc.send(alert("m", Severity.INFO, "same"));
        svc.sendForced(alert("m", Severity.INFO, "same"));
        assertEquals(2, log.received.size());
    }

    @Test
    void sendForcedToOnlyReachesTheNamedChannels() {
        FakeSink discord = new FakeSink(Channel.DISCORD);
        FakeSink log = new FakeSink(Channel.LOG);
        FakeSink game = new FakeSink(Channel.IN_GAME);
        AlertService svc = service(settings(on(Severity.INFO), on(Severity.INFO), on(Severity.INFO)),
                List.of(discord, log, game));
        svc.sendForced(alert("m", Severity.INFO, "x"), java.util.EnumSet.of(Channel.LOG));
        svc.sendForced(alert("m", Severity.INFO, "x"), java.util.EnumSet.of(Channel.LOG));
        assertEquals(2, log.received.size());
        assertEquals(0, discord.received.size());
        assertEquals(0, game.received.size());
    }

    @Test
    void sendForcedToStillHonoursChannelSettings() {
        FakeSink log = new FakeSink(Channel.LOG);
        AlertService svc = service(settings(on(Severity.INFO), on(Severity.INFO), on(Severity.WARNING)), List.of(log));
        svc.sendForced(alert("m", Severity.INFO, "x"), java.util.EnumSet.of(Channel.LOG));
        assertEquals(0, log.received.size());
    }

    @Test
    void failingSinkDoesNotStopOthers() {
        FakeSink a = new FakeSink(Channel.DISCORD);
        a.fail = true;
        FakeSink b = new FakeSink(Channel.LOG);
        AlertService svc = service(settings(on(Severity.INFO), on(Severity.INFO), on(Severity.INFO)), List.of(a, b));
        svc.sendForced(alert("m", Severity.INFO, "1"));
        svc.sendForced(alert("m", Severity.INFO, "2"));
        assertEquals(2, b.received.size());
        assertEquals(1, warnings.size());
        assertTrue(warnings.get(0).contains("DISCORD"));
        a.fail = false;
        svc.sendForced(alert("m", Severity.INFO, "3"));
        a.fail = true;
        svc.sendForced(alert("m", Severity.INFO, "4"));
        assertEquals(2, warnings.size());
    }

    @Test
    void replaceClosesOldSinksNotInNewListAndCloseClosesAll() throws InterruptedException {
        FakeSink keep = new FakeSink(Channel.LOG);
        FakeSink drop = new FakeSink(Channel.DISCORD);
        Map<Channel, ChannelSettings> s = settings(on(Severity.INFO), on(Severity.INFO), on(Severity.INFO));
        AlertService svc = service(s, List.of(keep, drop));
        svc.replace(s, List.of(keep), new AlertDeduper(clock, Duration.ofSeconds(300)));
        long end = System.currentTimeMillis() + 5000;
        while (!drop.closed && System.currentTimeMillis() < end) {
            Thread.sleep(10);
        }
        assertTrue(drop.closed);
        assertEquals(false, keep.closed);
        svc.close();
        assertTrue(keep.closed);
    }

    @Test
    void anErrorInOneSinkNeverStopsTheNext() {
        FakeSink log = new FakeSink(Channel.LOG);
        log.throwOnDeliver = new OutOfMemoryError("Java heap space");
        FakeSink game = new FakeSink(Channel.IN_GAME);
        game.throwOnDeliver = new StackOverflowError();
        FakeSink discord = new FakeSink(Channel.DISCORD);
        AlertService svc = service(settings(on(Severity.INFO), on(Severity.INFO), on(Severity.INFO)),
                List.of(log, game, discord));
        svc.sendForced(alert("m", Severity.CRITICAL, "k"));
        assertEquals(1, discord.received.size());
        assertEquals(2, warnings.size());
    }

    @Test
    void aFailingWarningNeverStopsTheNextSink() {
        FakeSink log = new FakeSink(Channel.LOG);
        log.throwOnDeliver = new OutOfMemoryError("Java heap space");
        FakeSink discord = new FakeSink(Channel.DISCORD);
        AlertService svc = new AlertService(settings(on(Severity.INFO), on(Severity.INFO), on(Severity.INFO)),
                List.of(log, discord), new AlertDeduper(clock, Duration.ofSeconds(300)), w -> {
                    throw new OutOfMemoryError();
                });
        svc.sendForced(alert("m", Severity.CRITICAL, "k"));
        assertEquals(1, discord.received.size());
    }

    @Test
    void sendForcedToSomeChannelsStillRespectsTheirSettings() {
        FakeSink game = new FakeSink(Channel.IN_GAME);
        FakeSink log = new FakeSink(Channel.LOG);
        FakeSink discord = new FakeSink(Channel.DISCORD);
        ChannelSettings off = new ChannelSettings(false, Severity.INFO, Map.of());
        AlertService svc = service(settings(on(Severity.INFO), off, on(Severity.INFO)), List.of(game, log, discord));
        svc.sendForced(alert("m", Severity.CRITICAL, "k"), java.util.EnumSet.of(Channel.LOG, Channel.DISCORD));
        assertEquals(0, game.received.size());
        assertEquals(1, log.received.size());
        assertEquals(0, discord.received.size());
    }
}
