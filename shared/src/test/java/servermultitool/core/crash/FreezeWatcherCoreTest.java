package servermultitool.core.crash;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import servermultitool.core.alert.Alert;
import servermultitool.core.alert.Severity;
import servermultitool.core.text.Texts;

class FreezeWatcherCoreTest {
    private static final Texts T = Texts.loadDefault();
    private static final long S = 1_000_000_000L;
    private static final long TICK = 1_000 * S;
    private static final ModGuess GUESS = new ModGuess("sophisticatedstorage", CrashConfidence.LIKELY, List.of(),
            List.of(new StackTraceElement("net.p3pp3rf1y.sophisticatedstorage.StorageBlockEntity", "dropContents",
                    "X.java", 1)));
    private static final StackTraceElement[] SAMPLE = {
            new StackTraceElement("net.p3pp3rf1y.sophisticatedstorage.StorageBlockEntity", "dropContents", "X.java", 1)};

    private final List<String> events = new ArrayList<>();
    private final List<CrashNote> notes = new ArrayList<>();
    private final List<CrashFingerprint> recorded = new ArrayList<>();
    private final List<Alert> sent = new ArrayList<>();
    private final List<Duration> flushLimits = new ArrayList<>();
    private final List<Long> sleeps = new ArrayList<>();
    private final List<List<StackTraceElement[]>> analysed = new ArrayList<>();
    private final FreezeState freeze = new FreezeState();

    /** Fake world: the test moves the clock and the last tick end by hand. */
    private class Fake implements FreezeWatcherCore.Ports {
        long now = TICK;
        long lastTick = TICK;
        boolean running = true;
        CrashSettings settings = CrashSettings.DEFAULTS;
        RuntimeException sampleThrows;
        RuntimeException sendThrows;
        RuntimeException noteThrows;
        boolean sampleNull;
        boolean quiet;
        boolean flushResult = true;
        Runnable onSend = () -> { };

        @Override
        public long nanoTime() {
            return now;
        }

        @Override
        public long lastTickEndNanos() {
            return lastTick;
        }

        @Override
        public boolean running() {
            return running;
        }

        @Override
        public CrashSettings settings() {
            return settings;
        }

        @Override
        public boolean quiet() {
            return quiet;
        }

        @Override
        public StackTraceElement[] sampleServerThread() {
            events.add("sample");
            if (sampleThrows != null) {
                throw sampleThrows;
            }
            return sampleNull ? null : SAMPLE;
        }

        @Override
        public void sleepMillis(long millis) {
            events.add("sleep");
            sleeps.add(millis);
        }

        @Override
        public FreezeFindings analyse(List<StackTraceElement[]> samples, long frozenMillis) {
            events.add("analyse");
            analysed.add(new ArrayList<>(samples));
            return new FreezeFindings(GUESS, "StorageBlockEntity.dropContents", Optional.of("Overworld 1/2/3"),
                    Optional.of("Steve"), frozenMillis);
        }

        @Override
        public long nowMillis() {
            return 1_700_000_000_000L;
        }

        @Override
        public void writeFreezeNote(CrashNote note) {
            events.add("note");
            assertTrue(freeze.latest().isPresent(), "findings published before the note");
            if (noteThrows != null) {
                throw noteThrows;
            }
            notes.add(note);
        }

        @Override
        public void clearFreezeNote() {
            events.add("clearNote");
        }

        @Override
        public void record(CrashFingerprint fp) {
            events.add("history");
            recorded.add(fp);
        }

        @Override
        public int countWithin(CrashFingerprint fp, Duration window) {
            return (int) recorded.stream().filter(fp::equals).count() + 2;
        }

        @Override
        public void send(Alert alert) {
            events.add("send");
            onSend.run();
            if (sendThrows != null) {
                throw sendThrows;
            }
            sent.add(alert);
        }

        @Override
        public boolean flush(Duration limit) {
            events.add("flush");
            flushLimits.add(limit);
            return flushResult;
        }
    }

    private FreezeWatcherCore core(Fake f, long watchdogMillis) {
        return new FreezeWatcherCore(T, f, freeze, watchdogMillis);
    }

    @Test
    void startupGateSkipsUntilATickFinished() throws Exception {
        Fake f = new Fake();
        f.lastTick = 0;
        f.now = 500 * S;
        FreezeWatcherCore c = core(f, 0);
        assertTrue(c.checkOnce().isEmpty());
        assertTrue(events.isEmpty());
    }

    @Test
    void notRunningIsIgnored() throws Exception {
        Fake f = new Fake();
        f.running = false;
        f.now = TICK + 100 * S;
        assertTrue(core(f, 0).checkOnce().isEmpty());
        assertTrue(events.isEmpty());
    }

    @Test
    void frozenSamplesFiveTimesHalfASecondApartThenNoteHistorySendFlush() throws Exception {
        Fake f = new Fake();
        FreezeWatcherCore c = core(f, 0);
        f.now = TICK + 14 * S;
        assertTrue(c.checkOnce().isEmpty());
        f.now = TICK + 15 * S;
        assertEquals(Optional.of(FreezeEvent.Kind.FROZEN), c.checkOnce());

        assertEquals(List.of("sample", "sleep", "sample", "sleep", "sample", "sleep", "sample", "sleep", "sample",
                "analyse", "note", "history", "send", "flush", "note"), events);
        assertEquals(List.of(500L, 500L, 500L, 500L), sleeps);
        assertEquals(5, analysed.get(0).size());
        assertEquals(List.of(Duration.ofSeconds(3)), flushLimits);

        CrashNote n = notes.get(0);
        assertEquals("FREEZE", n.kind());
        assertEquals(Optional.of(CrashFingerprint.FREEZE), n.cause());
        assertEquals(Optional.of("Overworld 1/2/3"), n.where());
        assertFalse(n.alertSent());
        assertTrue(n.nearbyCounts().orElseThrow().contains("Steve"));
        assertTrue(n.nearbyCounts().get().contains(T.get("crash.nearbyNotBlamed")));

        assertEquals(List.of(CrashFingerprint.of(GUESS, CrashFingerprint.FREEZE)), recorded);
        Alert a = sent.get(0);
        assertEquals(Severity.CRITICAL, a.severity());
        assertTrue(a.body().contains("sophisticatedstorage"), a.body());
        assertTrue(freeze.latest().orElseThrow().historyRecorded());
    }

    @Test
    void frozenAlertShowsTheRepeatCount() throws Exception {
        Fake f = new Fake();
        FreezeWatcherCore c = core(f, 0);
        f.now = TICK + 15 * S;
        c.checkOnce();
        // fake count = recorded (1) + 2 = 3
        String body = sent.get(0).body();
        assertTrue(body.contains("3rd freeze like this"), body);
    }

    @Test
    void findingsArePublishedBeforeTheAlert() throws Exception {
        Fake f = new Fake();
        f.onSend = () -> assertTrue(freeze.latest().isPresent());
        FreezeWatcherCore c = core(f, 0);
        f.now = TICK + 15 * S;
        c.checkOnce();
        assertEquals(1, sent.size());
    }

    @Test
    void aFreezeTheWatchdogAlreadyCountedIsNotRecordedAgain() throws Exception {
        // the watchdog claims the freeze between publish and record
        Fake claiming = new Fake() {
            @Override
            public void writeFreezeNote(CrashNote note) {
                super.writeFreezeNote(note);
                assertTrue(freeze.claimHistory());
            }
        };
        FreezeWatcherCore c = core(claiming, 0);
        claiming.now = TICK + 15 * S;
        c.checkOnce();
        assertTrue(recorded.isEmpty());
        assertEquals(1, sent.size());
    }

    @Test
    void nothingHappensOnceTheRunCrashedOrIsStopping() throws Exception {
        Fake f = new Fake();
        FreezeWatcherCore c = core(f, 0);
        f.quiet = true; // QuickCrash fired, or the server is stopping: worlds are saving
        f.now = TICK + 15 * S;
        assertTrue(c.checkOnce().isEmpty());
        f.now = TICK + 120 * S;
        assertTrue(c.checkOnce().isEmpty());
        assertTrue(events.isEmpty());
        assertTrue(notes.isEmpty());
        assertTrue(recorded.isEmpty());
        assertTrue(sent.isEmpty());
        assertTrue(freeze.latest().isEmpty());
    }

    @Test
    void goingQuietMidFreezeSendsNoMoreAlerts() throws Exception {
        Fake f = new Fake();
        FreezeWatcherCore c = core(f, 0);
        f.now = TICK + 15 * S;
        c.checkOnce();
        f.quiet = true;
        f.now = TICK + 60 * S;
        assertTrue(c.checkOnce().isEmpty());
        f.lastTick = TICK + 61 * S;
        f.now = TICK + 62 * S;
        assertTrue(c.checkOnce().isEmpty());
        assertEquals(1, sent.size());
    }

    @Test
    void deliveredFlushMarksTheNoteAlertSent() throws Exception {
        Fake f = new Fake();
        FreezeWatcherCore c = core(f, 0);
        f.now = TICK + 15 * S;
        c.checkOnce();
        assertEquals(2, notes.size());
        assertFalse(notes.get(0).alertSent());
        assertTrue(notes.get(1).alertSent());
        assertEquals(notes.get(0).withAlertSent(true), notes.get(1));
    }

    @Test
    void failedFlushLeavesTheNoteUnsent() throws Exception {
        Fake f = new Fake();
        f.flushResult = false;
        FreezeWatcherCore c = core(f, 0);
        f.now = TICK + 15 * S;
        c.checkOnce();
        assertEquals(1, notes.size());
        assertFalse(notes.get(0).alertSent());
    }

    @Test
    void noAlertSentRewriteWhenTheRunCrashedDuringTheFlush() throws Exception {
        Fake f = new Fake() {
            @Override
            public boolean flush(Duration limit) {
                quiet = true; // the watchdog or a crash fired while the alert went out
                return super.flush(limit);
            }
        };
        FreezeWatcherCore c = core(f, 0);
        f.now = TICK + 15 * S;
        c.checkOnce();
        assertEquals(1, notes.size());
        assertFalse(notes.get(0).alertSent());
    }

    @Test
    void stillFrozenAlertsOnceWithoutSamplingOrRecordingAgain() throws Exception {
        Fake f = new Fake();
        FreezeWatcherCore c = core(f, 0);
        f.now = TICK + 15 * S;
        c.checkOnce();
        events.clear();
        f.now = TICK + 59 * S;
        assertTrue(c.checkOnce().isEmpty());
        f.now = TICK + 60 * S;
        assertEquals(Optional.of(FreezeEvent.Kind.STILL_FROZEN), c.checkOnce());
        assertEquals(List.of("send", "flush"), events);
        assertEquals(1, recorded.size());
        assertEquals(Severity.CRITICAL, sent.get(1).severity());
        assertTrue(sent.get(1).title().contains("60"), sent.get(1).title());
        f.now = TICK + 90 * S;
        assertTrue(c.checkOnce().isEmpty());
    }

    @Test
    void stillFrozenComesAtHalfTheWatchdogLimit() throws Exception {
        Fake f = new Fake();
        FreezeWatcherCore c = core(f, 40_000);
        f.now = TICK + 15 * S;
        c.checkOnce();
        f.now = TICK + 20 * S;
        assertEquals(Optional.of(FreezeEvent.Kind.STILL_FROZEN), c.checkOnce());
    }

    @Test
    void recoveredClearsTheNoteAndStateAndSendsAWarning() throws Exception {
        Fake f = new Fake();
        FreezeWatcherCore c = core(f, 0);
        f.now = TICK + 15 * S;
        c.checkOnce();
        events.clear();
        f.now = TICK + 25 * S;
        f.lastTick = TICK + 24 * S;
        assertEquals(Optional.of(FreezeEvent.Kind.RECOVERED), c.checkOnce());
        assertEquals(List.of("clearNote", "send"), events);
        assertTrue(freeze.latest().isEmpty());
        Alert a = sent.get(1);
        assertEquals(Severity.WARNING, a.severity());
        assertEquals(1, recorded.size());
    }

    @Test
    void aSecondFreezeIsCountedAgain() throws Exception {
        Fake f = new Fake();
        FreezeWatcherCore c = core(f, 0);
        f.now = TICK + 15 * S;
        c.checkOnce();
        f.lastTick = TICK + 20 * S;
        f.now = TICK + 21 * S;
        c.checkOnce();
        f.now = TICK + 35 * S;
        assertEquals(Optional.of(FreezeEvent.Kind.FROZEN), c.checkOnce());
        assertEquals(2, recorded.size());
    }

    @Test
    void newSettingsAreAppliedByTheWatcher() throws Exception {
        Fake f = new Fake();
        FreezeWatcherCore c = core(f, 0);
        f.settings = new CrashSettings(30, 60, 60, 1, 7, 90, 50.0);
        f.now = TICK + 15 * S;
        assertTrue(c.checkOnce().isEmpty());
        f.now = TICK + 30 * S;
        assertEquals(Optional.of(FreezeEvent.Kind.FROZEN), c.checkOnce());
        assertEquals(List.of(Duration.ofSeconds(1)), flushLimits);
    }

    @Test
    void nullSettingsFallBackToDefaults() throws Exception {
        Fake f = new Fake();
        f.settings = null;
        FreezeWatcherCore c = core(f, 0);
        f.now = TICK + 15 * S;
        assertEquals(Optional.of(FreezeEvent.Kind.FROZEN), c.checkOnce());
    }

    @Test
    void failingStepsNeverStopTheRest() throws Exception {
        Fake f = new Fake();
        f.sampleThrows = new IllegalStateException("boom");
        f.noteThrows = new IllegalStateException("disk");
        f.sendThrows = new IllegalStateException("net");
        FreezeWatcherCore c = core(f, 0);
        f.now = TICK + 15 * S;
        assertDoesNotThrow(c::checkOnce);
        assertTrue(events.contains("analyse"));
        assertTrue(events.contains("history"));
        assertTrue(events.contains("flush"));
        for (StackTraceElement[] s : analysed.get(0)) {
            assertEquals(0, s.length);
        }
    }

    @Test
    void nullSamplesBecomeEmptyAndTheSampleListIsReused() throws Exception {
        List<List<StackTraceElement[]>> seen = new ArrayList<>();
        Fake g = new Fake() {
            @Override
            public FreezeFindings analyse(List<StackTraceElement[]> samples, long frozenMillis) {
                seen.add(samples);
                return super.analyse(samples, frozenMillis);
            }
        };
        g.sampleNull = true;
        FreezeWatcherCore c = core(g, 0);
        g.now = TICK + 15 * S;
        c.checkOnce();
        g.lastTick = TICK + 20 * S;
        g.now = TICK + 21 * S;
        c.checkOnce();
        g.now = TICK + 35 * S;
        c.checkOnce();
        assertEquals(2, seen.size());
        assertSame(seen.get(0), seen.get(1));
        for (StackTraceElement[] s : analysed.get(0)) {
            assertEquals(0, s.length);
        }
    }

    @Test
    void analyseFailingStillAlertsWithAnUnknownMod() throws Exception {
        Fake f = new Fake() {
            @Override
            public FreezeFindings analyse(List<StackTraceElement[]> samples, long frozenMillis) {
                throw new OutOfMemoryError("test");
            }
        };
        FreezeWatcherCore c = core(f, 0);
        f.now = TICK + 15 * S;
        assertDoesNotThrow(c::checkOnce);
        assertEquals(1, sent.size());
        assertEquals(ModGuess.UNKNOWN, notes.get(0).guess().modId());
    }
}
