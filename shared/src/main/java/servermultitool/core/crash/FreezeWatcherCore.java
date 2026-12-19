package servermultitool.core.crash;

import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import servermultitool.core.alert.Alert;
import servermultitool.core.text.Texts;

/**
 * One freeze watcher step, called about once a second by the watcher thread, which owns this object and the
 * {@link FreezeWatch} inside it (neither is thread-safe). Settings come in through {@link Ports#settings()} (a
 * volatile read on the module side) and are applied here, on the watcher thread.
 *
 * <p>On FROZEN: five stack samples of the server thread 500 ms apart into a pre-allocated array, analysis, findings
 * published to {@link FreezeState} first (so a watchdog stop during the alert still has them), the freeze note on
 * disk, one history line (only if this path wins {@link FreezeState#claimHistory()}), the critical alert with the
 * repeat count, then a flush of at most {@code crashFlushSeconds}; when that flush delivered everything, the note is
 * saved again with {@code alertSent=true}. Once {@link Ports#quiet()} (crashed or stopping), it does nothing. STILL_FROZEN sends its alert; RECOVERED clears
 * the note and the state and sends a warning. Every step is guarded on its own; only an interrupt gets out.
 */
public final class FreezeWatcherCore {
    /** What the watcher needs from the outside; each call may fail in any way. */
    public interface Ports {
        long nanoTime();

        /** When the last whole tick ended ({@code System.nanoTime()}); 0 before the first one. */
        long lastTickEndNanos();

        /** False while the server is not running normally (stopping, or the module stopped). */
        boolean running();

        CrashSettings settings();

        /**
         * True once this run crashed or the server is stopping (a slow world save after a crash or a stop is not a
         * freeze). The watcher then does nothing.
         */
        boolean quiet();

        /** The server thread's current stack; may be null. */
        StackTraceElement[] sampleServerThread();

        void sleepMillis(long millis) throws InterruptedException;

        FreezeFindings analyse(List<StackTraceElement[]> samples, long frozenMillis);

        long nowMillis();

        void writeFreezeNote(CrashNote note);

        void clearFreezeNote();

        void record(CrashFingerprint fp);

        int countWithin(CrashFingerprint fp, Duration window);

        void send(Alert alert);

        /** Waits up to {@code limit} for queued alerts; true when nothing is left queued. */
        boolean flush(Duration limit);
    }

    public static final int SAMPLES = 5;
    public static final long SAMPLE_GAP_MILLIS = 500;
    public static final String KIND_FREEZE = "FREEZE";
    private static final StackTraceElement[] NO_FRAMES = new StackTraceElement[0];
    private static final ModGuess UNKNOWN_GUESS =
            new ModGuess(ModGuess.UNKNOWN, CrashConfidence.POSSIBLE, List.of(), List.of());

    private final Texts texts;
    private final Ports ports;
    private final FreezeState freeze;
    private final long watchdogMillis;
    private final FreezeWatch watch;
    /** Pre-allocated so a freeze on a nearly full heap still has room for its samples. */
    private final StackTraceElement[][] samples = new StackTraceElement[SAMPLES][];
    private final List<StackTraceElement[]> sampleView = Arrays.asList(samples);
    private CrashSettings applied;
    private FreezeFindings current;

    public FreezeWatcherCore(Texts texts, Ports ports, FreezeState freeze, long watchdogMillis) {
        this.texts = texts;
        this.ports = ports;
        this.freeze = freeze;
        this.watchdogMillis = Math.max(0, watchdogMillis);
        this.applied = CrashSettings.DEFAULTS;
        this.watch = new FreezeWatch(applied, this.watchdogMillis);
        Arrays.fill(samples, NO_FRAMES);
    }

    /** One check. Returns the state change it handled, if any. Only an interrupt (stop) is thrown. */
    public Optional<FreezeEvent.Kind> checkOnce() throws InterruptedException {
        long last = ports.lastTickEndNanos();
        if (last == 0) {
            return Optional.empty(); // no tick finished yet: starting up or loading worlds
        }
        if (quiet()) {
            return Optional.empty();
        }
        CrashSettings s = settings();
        if (s != applied) {
            applied = s;
            watch.updateSettings(s, watchdogMillis);
        }
        Optional<FreezeEvent> e = watch.check(ports.nanoTime(), last, ports.running());
        if (e.isEmpty()) {
            return Optional.empty();
        }
        FreezeEvent ev = e.get();
        switch (ev.kind()) {
            case FROZEN -> frozen(ev, s);
            case STILL_FROZEN -> stillFrozen(ev, s);
            case RECOVERED -> recovered(ev, s);
            default -> { }
        }
        return Optional.of(ev.kind());
    }

    private boolean quiet() {
        try {
            return ports.quiet();
        } catch (Throwable t) {
            return false;
        }
    }

    private CrashSettings settings() {
        try {
            CrashSettings s = ports.settings();
            return s == null ? CrashSettings.DEFAULTS : s;
        } catch (Throwable t) {
            return applied;
        }
    }

    private void frozen(FreezeEvent ev, CrashSettings s) throws InterruptedException {
        for (int i = 0; i < SAMPLES; i++) {
            StackTraceElement[] got = null;
            try {
                got = ports.sampleServerThread();
            } catch (Throwable ignored) {
                // an empty sample
            }
            samples[i] = got == null ? NO_FRAMES : got;
            if (i < SAMPLES - 1) {
                ports.sleepMillis(SAMPLE_GAP_MILLIS);
            }
        }
        FreezeFindings f = null;
        try {
            f = ports.analyse(sampleView, ev.frozenMillis());
        } catch (Throwable ignored) {
            // unknown below
        }
        Arrays.fill(samples, NO_FRAMES); // let the stacks go
        if (f == null) {
            f = new FreezeFindings(UNKNOWN_GUESS, "", Optional.empty(), Optional.empty(), ev.frozenMillis());
        }
        current = f;
        ModGuess guess = f.guess() == null ? UNKNOWN_GUESS : f.guess();

        // 1. publish, so a watchdog stop from here on uses these findings
        try {
            freeze.set(f, false);
        } catch (Throwable ignored) {
            // the watchdog attributes on its own
        }
        // 2. disk
        CrashNote note = null;
        try {
            Optional<String> nearby = Optional.empty();
            if (f.nearbyPlayer() != null && f.nearbyPlayer().isPresent()) {
                nearby = Optional.of(texts.get("crash.note.nearbyPlayer", f.nearbyPlayer().get(),
                        texts.get("crash.nearbyNotBlamed")));
            }
            note = new CrashNote(ports.nowMillis(), KIND_FREEZE, guess,
                    f.where() == null ? Optional.empty() : f.where(), nearby, false,
                    Optional.of(CrashFingerprint.FREEZE));
            ports.writeFreezeNote(note);
        } catch (Throwable ignored) {
            // the alert may still get out
        }
        // 3. history, once per freeze
        CrashFingerprint fp = null;
        try {
            fp = CrashFingerprint.of(guess, CrashFingerprint.FREEZE);
            if (freeze.claimHistory()) {
                ports.record(fp);
            }
        } catch (Throwable ignored) {
            // count stays as it was
        }
        // 4. network
        send(ev, f, fp, s);
        boolean delivered = flush(s);
        // 5. delivered: the next start only points to the report (unless this run is crashing or stopping)
        if (delivered && note != null && !quiet()) {
            try {
                ports.writeFreezeNote(note.withAlertSent(true));
            } catch (Throwable ignored) {
                // the next start alerts again; better twice than never
            }
        }
    }

    private void stillFrozen(FreezeEvent ev, CrashSettings s) {
        FreezeFindings f = findings(ev);
        CrashFingerprint fp = null;
        try {
            fp = CrashFingerprint.of(f.guess() == null ? UNKNOWN_GUESS : f.guess(), CrashFingerprint.FREEZE);
        } catch (Throwable ignored) {
            // no repeat line
        }
        send(ev, f, fp, s);
        flush(s);
    }

    private void recovered(FreezeEvent ev, CrashSettings s) {
        FreezeFindings f = findings(ev);
        try {
            ports.clearFreezeNote();
        } catch (Throwable ignored) {
            // the next start may call it a freeze kill; better than nothing
        }
        try {
            freeze.clear();
        } catch (Throwable ignored) {
            // nothing else to do
        }
        current = null;
        send(ev, f, null, s);
    }

    private FreezeFindings findings(FreezeEvent ev) {
        FreezeFindings f = current;
        return f != null ? f
                : new FreezeFindings(UNKNOWN_GUESS, "", Optional.empty(), Optional.empty(), ev.frozenMillis());
    }

    private void send(FreezeEvent ev, FreezeFindings f, CrashFingerprint fp, CrashSettings s) {
        int repeats = 0;
        if (fp != null) {
            try {
                repeats = ports.countWithin(fp, Duration.ofDays(s.repeatWindowDays()));
            } catch (Throwable ignored) {
                // no repeat line
            }
        }
        try {
            ports.send(CrashReportText.freezeAlert(texts, ev, f, repeats, s.repeatWindowDays()));
        } catch (Throwable ignored) {
            // nothing more to do
        }
    }

    /** True when nothing is left queued. */
    private boolean flush(CrashSettings s) {
        try {
            return ports.flush(Duration.ofSeconds(Math.max(0, s.crashFlushSeconds())));
        } catch (Throwable ignored) {
            return false;
        }
    }
}
