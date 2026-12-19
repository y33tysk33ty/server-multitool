package servermultitool.core.crash;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import servermultitool.core.activity.ActivityEntry;
import servermultitool.core.activity.ActivityType;
import servermultitool.core.alert.Alert;
import servermultitool.core.alert.Channel;
import servermultitool.core.text.Texts;
import servermultitool.testutil.TestClock;

class QuickCrashTest {
    private static final Texts T = Texts.loadDefault();
    private static final ModGuess GUESS = new ModGuess("examplemachines", CrashConfidence.LIKELY, List.of(),
            List.of(new StackTraceElement("com.example.Grinder", "tick", "Grinder.java", 10)));

    private final TestClock clock = new TestClock();
    private final List<String> events = new ArrayList<>();
    private final List<CrashNote> notes = new ArrayList<>();
    private final List<CrashFingerprint> recorded = new ArrayList<>();
    private final List<Alert> sent = new ArrayList<>();
    private final List<java.util.Set<Channel>> sentTo = new ArrayList<>();
    private final List<Duration> flushLimits = new ArrayList<>();
    private final FreezeState freeze = new FreezeState();

    /** A fake set of ports that records the order things happen in. */
    private class Fake implements QuickCrashCore.Ports {
        Throwable attributeThrows;
        Throwable sendThrows;
        Runnable onSend = () -> { };
        boolean flushResult = true;
        long flushSleepMillis;

        @Override
        public ModGuess attribute(Throwable cause) {
            events.add("attribute");
            if (attributeThrows instanceof Error e) {
                throw e;
            }
            if (attributeThrows instanceof RuntimeException e) {
                throw e;
            }
            return GUESS;
        }

        @Override
        public void writeCrashNote(CrashNote note) {
            events.add("note");
            notes.add(note);
        }

        @Override
        public int countWithin(CrashFingerprint fp, Duration window) {
            return (int) recorded.stream().filter(fp::equals).count();
        }

        @Override
        public void record(CrashFingerprint fp) {
            events.add("history");
            recorded.add(fp);
        }

        @Override
        public void send(Alert alert, java.util.Set<Channel> channels) {
            events.add("send");
            sent.add(alert);
            sentTo.add(channels);
            onSend.run();
            if (sendThrows instanceof Error e) {
                throw e;
            }
        }

        @Override
        public boolean flush(Duration limit) {
            events.add("flush");
            flushLimits.add(limit);
            if (flushSleepMillis > 0) {
                try {
                    Thread.sleep(Math.min(flushSleepMillis, limit.toMillis()));
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            return flushResult;
        }
    }

    private QuickCrashCore core(Fake ports, CrashSettings s) {
        return new QuickCrashCore(T, () -> s, clock, freeze, ports);
    }

    private static CrashSettings flushSeconds(int secs) {
        CrashSettings d = CrashSettings.DEFAULTS;
        return new CrashSettings(d.freezeSeconds(), d.stillFrozenSeconds(), d.snapshotIntervalSeconds(), secs,
                d.repeatWindowDays(), d.memoryFullPercent(), d.crashSignMspt());
    }

    @Test
    void anyThrowableIsSwallowedAndVanillaContinues() {
        Fake f = new Fake();
        f.attributeThrows = new OutOfMemoryError("Java heap space");
        f.sendThrows = new StackOverflowError();
        QuickCrashCore c = core(f, CrashSettings.DEFAULTS);
        assertDoesNotThrow(() -> c.onCrash(new IllegalStateException("boom"), false, Optional.empty(),
                Optional.empty(), 0));
        // attribution failed, so the note names no mod, but it is still written first
        assertEquals(ModGuess.UNKNOWN, notes.get(0).guess().modId());
        assertTrue(events.contains("flush"));
    }

    @Test
    void failingPortsNeverThrowEvenWhenEverythingFails() {
        QuickCrashCore.Ports broken = new QuickCrashCore.Ports() {
            @Override
            public ModGuess attribute(Throwable cause) {
                throw new LinkageError("x");
            }

            @Override
            public void writeCrashNote(CrashNote note) {
                throw new OutOfMemoryError();
            }

            @Override
            public int countWithin(CrashFingerprint fp, Duration window) {
                throw new IllegalStateException();
            }

            @Override
            public void record(CrashFingerprint fp) {
                throw new OutOfMemoryError();
            }

            @Override
            public void send(Alert alert, java.util.Set<Channel> channels) {
                throw new AssertionError();
            }

            @Override
            public boolean flush(Duration limit) {
                throw new InternalError();
            }
        };
        QuickCrashCore c = new QuickCrashCore(T, () -> CrashSettings.DEFAULTS, clock, freeze, broken);
        assertDoesNotThrow(() -> c.onCrash(null, false, Optional.empty(), Optional.empty(), 0));
        QuickCrashCore nullSettings = new QuickCrashCore(T, () -> null, clock, freeze, broken);
        assertDoesNotThrow(() -> nullSettings.onCrash(new RuntimeException(), true, Optional.empty(),
                Optional.empty(), 0));
    }

    @Test
    void diskBeforeNetwork() {
        Fake f = new Fake();
        core(f, CrashSettings.DEFAULTS).onCrash(new IllegalStateException("boom"), false,
                Optional.of("Overworld 1/2/3"), Optional.empty(), 0);
        assertEquals(List.of("attribute", "note", "history", "send", "flush", "note"), events);
        CrashNote first = notes.get(0);
        assertEquals("CRASH", first.kind());
        assertFalse(first.alertSent());
        assertEquals(Optional.of("Overworld 1/2/3"), first.where());
        assertEquals(Optional.of("java.lang.IllegalStateException"), first.cause());
        assertTrue(notes.get(1).alertSent());
        assertEquals(new CrashFingerprint("examplemachines", "java.lang.IllegalStateException",
                List.of("com.example.Grinder#tick")), recorded.get(0));
    }

    @Test
    void crashAndWatchdogAlertsGoToLogAndDiscordOnlyNeverInGame() {
        Fake f = new Fake();
        core(f, CrashSettings.DEFAULTS).onCrash(new IllegalStateException("boom"), false, Optional.empty(),
                Optional.empty(), 0);
        assertEquals(java.util.Set.of(Channel.LOG, Channel.DISCORD), sentTo.get(0));
        Fake w = new Fake();
        new QuickCrashCore(T, () -> CrashSettings.DEFAULTS, clock, new FreezeState(), w).onCrash(
                new Error("watchdog"), true, Optional.empty(), Optional.empty(), 60);
        assertEquals(java.util.Set.of(Channel.LOG, Channel.DISCORD), sentTo.get(1));
        assertFalse(sentTo.get(1).contains(Channel.IN_GAME));
    }

    @Test
    void kindIsTheInnermostCause() {
        Fake f = new Fake();
        Exception wrapped = new RuntimeException("outer", new IllegalArgumentException("inner"));
        core(f, CrashSettings.DEFAULTS).onCrash(wrapped, false, Optional.empty(), Optional.empty(), 0);
        assertEquals("java.lang.IllegalArgumentException", recorded.get(0).kind());
    }

    @Test
    void noteStaysUnsentWhenFlushDidNotFinish() {
        Fake f = new Fake();
        f.flushResult = false;
        core(f, CrashSettings.DEFAULTS).onCrash(new IllegalStateException(), false, Optional.empty(),
                Optional.empty(), 0);
        assertEquals(1, notes.size());
        assertFalse(notes.get(0).alertSent());
    }

    @Test
    void flushLimitRespected() {
        Fake f = new Fake();
        f.flushSleepMillis = 10_000;
        long start = System.nanoTime();
        core(f, flushSeconds(1)).onCrash(new IllegalStateException(), false, Optional.empty(), Optional.empty(), 0);
        long tookMillis = (System.nanoTime() - start) / 1_000_000;
        assertEquals(List.of(Duration.ofSeconds(1)), flushLimits);
        assertTrue(tookMillis < 3000, "took " + tookMillis + " ms");
    }

    @Test
    void zeroFlushSecondsNeverWaits() {
        Fake f = new Fake();
        core(f, flushSeconds(0)).onCrash(new IllegalStateException(), false, Optional.empty(), Optional.empty(), 0);
        assertEquals(List.of(Duration.ZERO), flushLimits);
    }

    @Test
    void reentryIgnored() {
        Fake f = new Fake();
        QuickCrashCore c = core(f, CrashSettings.DEFAULTS);
        List<Boolean> inner = new ArrayList<>();
        f.onSend = () -> inner.add(c.onCrash(new IllegalStateException("again"), false, Optional.empty(),
                Optional.empty(), 0));
        assertTrue(c.onCrash(new IllegalStateException(), false, Optional.empty(), Optional.empty(), 0));
        assertEquals(List.of(false), inner);
        assertFalse(c.onCrash(new IllegalStateException(), true, Optional.empty(), Optional.empty(), 0));
        assertEquals(1, sent.size());
        assertEquals(1, recorded.size());
    }

    @Test
    void watchdogUsesFreezeFindingsAndCountsAsFreeze() {
        Fake f = new Fake();
        FreezeFindings found = new FreezeFindings(GUESS, "Grinder.tick", Optional.of("Overworld 5/6/7"),
                Optional.of("Alex"), 20_000);
        freeze.set(found, false);
        core(f, CrashSettings.DEFAULTS).onCrash(new Error("hang"), true, Optional.empty(), Optional.empty(), 61);
        assertFalse(events.contains("attribute"));
        CrashNote n = notes.get(0);
        assertEquals("WATCHDOG", n.kind());
        assertEquals(Optional.of("Overworld 5/6/7"), n.where());
        assertTrue(n.nearbyCounts().orElse("").contains("Alex"));
        assertEquals(CrashFingerprint.FREEZE, recorded.get(0).kind());
        assertTrue(freeze.latest().orElseThrow().historyRecorded());
        assertFalse(freeze.claimHistory(), "the freeze watcher must not record it again");
        assertTrue(sent.get(0).title().contains("61"));
    }

    @Test
    void watchdogAfterRecordedFreezeDoesNotRecordHistoryAgain() {
        Fake f = new Fake();
        FreezeFindings found = new FreezeFindings(GUESS, "Grinder.tick", Optional.empty(), Optional.empty(), 20_000);
        recorded.add(CrashFingerprint.of(GUESS, CrashFingerprint.FREEZE)); // the freeze watcher recorded it
        freeze.set(found, true);
        core(f, CrashSettings.DEFAULTS).onCrash(new Error("hang"), true, Optional.empty(), Optional.empty(), 61);
        assertFalse(events.contains("history"));
        assertEquals(1, recorded.size());
        assertEquals("WATCHDOG", notes.get(0).kind());
        assertEquals(1, sent.size());
    }

    @Test
    void watchdogWithoutFreezeAttributesTheStuckStack() {
        Fake f = new Fake();
        core(f, CrashSettings.DEFAULTS).onCrash(new Error("hang"), true, Optional.empty(), Optional.empty(), 61);
        assertTrue(events.contains("attribute"));
        assertEquals(CrashFingerprint.FREEZE, recorded.get(0).kind());
    }

    @Test
    void repeatCountReachesTheAlert() {
        Fake f = new Fake();
        recorded.add(new CrashFingerprint("examplemachines", "java.lang.IllegalStateException",
                List.of("com.example.Grinder#tick")));
        core(f, CrashSettings.DEFAULTS).onCrash(new IllegalStateException(), false, Optional.empty(),
                Optional.empty(), 0);
        assertTrue(sent.get(0).body().contains("2nd"), sent.get(0).body());
    }

    @Test
    void nearbyLineNamesPlayersNotBlamed() {
        ActivityEntry e = new ActivityEntry(UUID.randomUUID(), "Alex", ActivityType.BLOCK_BREAK, "minecraft:chest",
                "minecraft:overworld", 1, 2, 3, 1_000L);
        Optional<String> line = QuickCrashCore.nearbyLine(T, List.of(e, e), 6_000L);
        assertTrue(line.orElseThrow().contains("Alex"));
        assertTrue(line.get().contains("not blamed"));
        assertTrue(line.get().contains("5s"));
        assertEquals(Optional.empty(), QuickCrashCore.nearbyLine(T, List.of(), 6_000L));
    }
}
