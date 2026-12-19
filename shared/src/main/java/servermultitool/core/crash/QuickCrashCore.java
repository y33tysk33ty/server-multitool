package servermultitool.core.crash;

import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;
import servermultitool.core.activity.ActivityEntry;
import servermultitool.core.alert.Alert;
import servermultitool.core.alert.Channel;
import servermultitool.core.text.Ago;
import servermultitool.core.text.Texts;

/**
 * The quick part of a crash, at crash time: attribute, write the note to disk, count it in the history, send the
 * alert, wait for it at most {@code crashFlushSeconds}. Runs once per instance (a second or nested call returns at
 * once). Every step is guarded on its own and the whole body is inside {@code catch (Throwable)}: nothing ever
 * reaches the game, so vanilla carries on exactly as before.
 */
public final class QuickCrashCore {
    /** What the crash path needs from the outside; each call may fail in any way. */
    public interface Ports {
        ModGuess attribute(Throwable cause);

        void writeCrashNote(CrashNote note);

        int countWithin(CrashFingerprint fp, Duration window);

        void record(CrashFingerprint fp);

        /** Sends to the given channels only, each still subject to its own settings. */
        void send(Alert alert, Set<Channel> channels);

        /** Waits up to {@code limit} for queued alerts; true when nothing is left queued. */
        boolean flush(Duration limit);
    }

    public static final String KIND_CRASH = "CRASH";
    public static final String KIND_WATCHDOG = "WATCHDOG";
    /**
     * Where a crash-time alert goes: never in game (spec: the server is going down, and the in-game send would run
     * on the crashing server thread). Built once, so crash time allocates nothing for it.
     */
    public static final Set<Channel> CRASH_CHANNELS = Set.of(Channel.LOG, Channel.DISCORD);
    private static final ModGuess UNKNOWN_GUESS =
            new ModGuess(ModGuess.UNKNOWN, CrashConfidence.POSSIBLE, List.of(), List.of());
    private static final int MAX_NEARBY = 5;
    private static final int MAX_CAUSES = 32;

    private final Texts texts;
    private final Supplier<CrashSettings> settings;
    private final Clock clock;
    private final FreezeState freeze;
    private final Ports ports;
    private final AtomicBoolean fired = new AtomicBoolean();

    public QuickCrashCore(Texts texts, Supplier<CrashSettings> settings, Clock clock, FreezeState freeze, Ports ports) {
        this.texts = texts;
        this.settings = settings;
        this.clock = clock;
        this.freeze = freeze;
        this.ports = ports;
    }

    /** True once a crash was handled by this instance. */
    public boolean fired() {
        return fired.get();
    }

    /**
     * Handles one crash. {@code where} and {@code nearby} are what the caller found about the crash spot (crashes);
     * a watchdog stop uses the current freeze's findings instead when there are some. Returns false when ignored
     * (already handled, or re-entered); never throws.
     */
    public boolean onCrash(Throwable cause, boolean watchdog, Optional<String> where, Optional<String> nearby,
                           long watchdogSeconds) {
        try {
            if (!fired.compareAndSet(false, true)) {
                return false;
            }
        } catch (Throwable t) {
            return false;
        }
        try {
            run(cause, watchdog, where, nearby, watchdogSeconds);
        } catch (Throwable ignored) {
            // never make a crash worse
        }
        return true;
    }

    private void run(Throwable cause, boolean watchdog, Optional<String> where, Optional<String> nearby,
                     long watchdogSeconds) {
        CrashSettings s = CrashSettings.DEFAULTS;
        try {
            CrashSettings got = settings.get();
            if (got != null) {
                s = got;
            }
        } catch (Throwable ignored) {
            // defaults
        }
        long now = 0;
        try {
            now = clock.millis();
        } catch (Throwable ignored) {
            // time 0 is still a note
        }
        FreezeState.Latest frozen = null;
        if (watchdog) {
            try {
                frozen = freeze.latest().orElse(null);
            } catch (Throwable ignored) {
                // no freeze findings
            }
        }

        // 1. attribute
        ModGuess guess = UNKNOWN_GUESS;
        Optional<String> spot = where == null ? Optional.empty() : where;
        Optional<String> around = nearby == null ? Optional.empty() : nearby;
        try {
            if (frozen != null) {
                FreezeFindings f = frozen.findings();
                guess = f.guess() == null ? UNKNOWN_GUESS : f.guess();
                if (f.where() != null && f.where().isPresent()) {
                    spot = f.where();
                }
                if (f.nearbyPlayer() != null && f.nearbyPlayer().isPresent()) {
                    around = Optional.of(texts.get("crash.note.nearbyPlayer", f.nearbyPlayer().get(),
                            texts.get("crash.nearbyNotBlamed")));
                }
            } else {
                ModGuess g = ports.attribute(cause);
                if (g != null) {
                    guess = g;
                }
            }
        } catch (Throwable ignored) {
            // unknown mod
        }
        String kind = CrashFingerprint.FREEZE;
        if (!watchdog) {
            try {
                kind = innermostCauseClass(cause);
            } catch (Throwable ignored) {
                kind = "unknown";
            }
        }

        // 2. disk first
        CrashNote note = new CrashNote(now, watchdog ? KIND_WATCHDOG : KIND_CRASH, guess, spot, around, false,
                Optional.of(kind));
        try {
            ports.writeCrashNote(note);
        } catch (Throwable ignored) {
            // the alert may still get out
        }

        // 3. history, once per crash: a watchdog stop of an already counted freeze is not counted again
        CrashFingerprint fp = CrashFingerprint.of(guess, kind);
        boolean mayRecord = true;
        if (frozen != null) {
            try {
                mayRecord = freeze.claimHistory(); // false: the freeze path already counted (or is counting) it
            } catch (Throwable ignored) {
                mayRecord = false;
            }
        }
        if (mayRecord) {
            try {
                ports.record(fp);
            } catch (Throwable ignored) {
                // count stays as it was
            }
        }
        int repeats = 0;
        try {
            repeats = ports.countWithin(fp, Duration.ofDays(s.repeatWindowDays()));
        } catch (Throwable ignored) {
            // no repeat line
        }

        // 4. network
        try {
            Alert alert = CrashReportText.quickCrashAlert(texts, guess, spot, repeats, s.repeatWindowDays(), watchdog,
                    watchdogSeconds);
            ports.send(alert, CRASH_CHANNELS);
        } catch (Throwable ignored) {
            // the next start alerts instead
        }
        boolean delivered = false;
        try {
            delivered = ports.flush(Duration.ofSeconds(Math.max(0, s.crashFlushSeconds())));
        } catch (Throwable ignored) {
            // counts as not delivered
        }
        if (delivered) {
            try {
                ports.writeCrashNote(note.withAlertSent(true));
            } catch (Throwable ignored) {
                // the next start alerts again; better twice than never
            }
        }
    }

    /** The class name of the innermost cause (a wrapper's cause tells more than the wrapper). */
    static String innermostCauseClass(Throwable t) {
        if (t == null) {
            return "unknown";
        }
        Throwable c = t;
        for (int i = 0; i < MAX_CAUSES && c.getCause() != null && c.getCause() != c; i++) {
            c = c.getCause();
        }
        return c.getClass().getName();
    }

    /** One line of the players who recently used things near the crash spot, newest first; never blamed. */
    public static Optional<String> nearbyLine(Texts t, List<ActivityEntry> entries, long nowMillis) {
        if (entries == null || entries.isEmpty()) {
            return Optional.empty();
        }
        List<String> names = new ArrayList<>();
        List<String> parts = new ArrayList<>();
        for (ActivityEntry e : entries) {
            if (parts.size() == MAX_NEARBY) {
                break;
            }
            if (e == null || e.playerName() == null || names.contains(e.playerName())) {
                continue;
            }
            names.add(e.playerName());
            String what = e.type().name().toLowerCase(java.util.Locale.ROOT).replace('_', ' ');
            parts.add(t.get("crash.note.nearbyEntry", e.playerName(), what, Ago.seconds(nowMillis - e.timeMillis())));
        }
        if (parts.isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(t.get("crash.note.nearby", t.get("crash.nearbyNotBlamed"), String.join(", ", parts)));
    }
}
