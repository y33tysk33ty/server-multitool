package servermultitool.mc.crash;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;
import servermultitool.core.crash.CrashFiles;
import servermultitool.core.crash.CrashSettings;
import servermultitool.core.crash.RollingSnapshot;
import servermultitool.core.text.Texts;

/**
 * Saves a small health snapshot every {@code snapshotIntervalSeconds} on its own daemon thread, so the next start can
 * explain a hard kill. Reads only values other threads publish through volatile fields. Each loop body is inside
 * {@code catch (Throwable)}; a failing disk is warned about once per failure streak, and once more when it recovers.
 */
final class SnapshotWriter {
    static final String THREAD_NAME = "SMT-CrashSnapshot";
    private static final String FILE = "snapshot.properties";

    /** Where the values come from; every supplier must be safe to call from this thread. */
    record Sources(Supplier<CrashSettings> settings, Supplier<Double> tps, Supplier<Double> mspt,
                   Supplier<List<String>> players, Supplier<Optional<String>> hotspot, long startMillis) {
    }

    private final Path dir;
    private final Sources sources;
    private final Consumer<String> warn;
    private final Consumer<String> info;
    private final Function<String, String> failedText;
    private final Supplier<String> recoveredText;
    private final CrashFiles files;
    private final Object lock = new Object();
    private volatile boolean running;
    private volatile Thread thread;
    /** True while saves keep failing, so the failure is warned once per streak; writer thread only. */
    private boolean inFailureStreak;

    /** {@code warn} gets the failure line, {@code info} the recovery line; both should reach alerts.log. */
    SnapshotWriter(Path dir, Texts texts, Sources sources, Consumer<String> warn, Consumer<String> info,
                   Function<String, String> failedText, Supplier<String> recoveredText) {
        this.dir = dir;
        this.sources = sources;
        this.warn = warn;
        this.info = info;
        this.failedText = failedText;
        this.recoveredText = recoveredText;
        // the writer reports a failure itself (once per streak), naming only the error class
        this.files = new CrashFiles(dir, texts, msg -> { });
    }

    void start() {
        stop();
        running = true;
        Thread t = new Thread(this::loop, THREAD_NAME);
        t.setDaemon(true);
        t.setPriority(Thread.MIN_PRIORITY);
        thread = t;
        t.start();
    }

    /** Stops the thread and waits briefly for it; safe to call more than once. */
    void stop() {
        running = false;
        Thread t = thread;
        thread = null;
        if (t != null) {
            synchronized (lock) {
                lock.notifyAll();
            }
            try {
                t.join(2000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }

    private void loop() {
        while (running) {
            try {
                long waitMillis = intervalMillis();
                synchronized (lock) {
                    long until = System.currentTimeMillis() + waitMillis;
                    for (long left = waitMillis; running && left > 0; left = until - System.currentTimeMillis()) {
                        lock.wait(left);
                    }
                }
                if (!running) {
                    break;
                }
                writeOnce();
            } catch (InterruptedException e) {
                break;
            } catch (Throwable t) {
                failed(t.getClass().getSimpleName());
            }
        }
    }

    private long intervalMillis() {
        try {
            CrashSettings s = sources.settings().get();
            int secs = s == null ? CrashSettings.DEFAULTS.snapshotIntervalSeconds() : s.snapshotIntervalSeconds();
            return Math.max(1, secs) * 1000L;
        } catch (Throwable t) {
            return CrashSettings.DEFAULTS.snapshotIntervalSeconds() * 1000L;
        }
    }

    /** Builds and saves one snapshot; writer thread only. */
    void writeOnce() {
        try {
            removeStaleTemp();
            Runtime rt = Runtime.getRuntime();
            long now = System.currentTimeMillis();
            RollingSnapshot s = new RollingSnapshot(now, number(sources.tps()), number(sources.mspt()),
                    rt.totalMemory() - rt.freeMemory(), rt.maxMemory(), players(),
                    hotspot(), Math.max(0, now - sources.startMillis()) / 1000);
            String failure = files.writeSnapshot(s).orElse(null);
            if (failure != null) {
                failed(failure);
            } else if (inFailureStreak) {
                inFailureStreak = false;
                infoSafe(recoveredText);
            }
        } catch (Throwable t) {
            failed(t.getClass().getSimpleName());
        }
    }

    private void failed(String what) {
        if (!inFailureStreak) {
            inFailureStreak = true;
            try {
                warn.accept(failedText.apply(what));
            } catch (Throwable ignored) {
                // a failing warning must not stop the writer
            }
        }
    }

    private void infoSafe(Supplier<String> text) {
        try {
            info.accept(text.get());
        } catch (Throwable ignored) {
            // nothing more to do
        }
    }

    /** A temp file left by a write that died half-way (for example a kill) is removed before the next write. */
    private void removeStaleTemp() {
        try {
            Files.deleteIfExists(dir.resolve(FILE + ".tmp"));
        } catch (Throwable ignored) {
            // the write itself will report a real problem
        }
    }

    private static double number(Supplier<Double> s) {
        try {
            Double d = s.get();
            return d == null ? Double.NaN : d;
        } catch (Throwable t) {
            return Double.NaN;
        }
    }

    private List<String> players() {
        try {
            List<String> p = sources.players().get();
            return p == null ? List.of() : p;
        } catch (Throwable t) {
            return List.of();
        }
    }

    private Optional<String> hotspot() {
        try {
            Optional<String> h = sources.hotspot().get();
            return h == null ? Optional.empty() : h;
        } catch (Throwable t) {
            return Optional.empty();
        }
    }
}
