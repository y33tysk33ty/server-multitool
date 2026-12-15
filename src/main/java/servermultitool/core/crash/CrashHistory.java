package servermultitool.core.crash;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import servermultitool.core.text.Texts;

/**
 * Remembers recent crashes and freezes so repeats can be counted. One line per entry:
 * {@code epochMillis<TAB>modId<TAB>kind<TAB>frame1|frame2|frame3}. Never throws; warns once at most.
 */
public final class CrashHistory {
    private static final Duration KEEP = Duration.ofDays(90);

    private record Entry(long millis, CrashFingerprint fp) { }

    private final Path file;
    private final Clock clock;
    private final Texts texts;
    private final Consumer<String> warn;
    private final List<Entry> entries = new ArrayList<>();
    private boolean warned;

    private CrashHistory(Path file, Clock clock, Texts texts, Consumer<String> warn) {
        this.file = file;
        this.clock = clock;
        this.texts = texts;
        this.warn = warn;
    }

    /** Warnings are staff text from {@code Texts} ({@code crash.log.history*}). */
    public static CrashHistory load(Path tsv, Clock c, Texts texts, Consumer<String> warn) {
        CrashHistory h = new CrashHistory(tsv, c, texts, warn);
        h.read();
        return h;
    }

    private void read() {
        if (!Files.isRegularFile(file)) {
            return;
        }
        long cutoff = clock.millis() - KEEP.toMillis();
        boolean dropped = false;
        try {
            for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
                if (line.isBlank()) {
                    continue;
                }
                Entry e = parse(line);
                if (e == null) {
                    dropped = true;
                    warnOnce("crash.log.historyBadLines", null);
                } else if (e.millis() < cutoff) {
                    dropped = true;
                } else {
                    entries.add(e);
                }
            }
        } catch (IOException | RuntimeException e) {
            warnOnce("crash.log.historyFailed", e);
            return;
        }
        if (dropped) {
            rewrite();
        }
    }

    private static Entry parse(String line) {
        String[] p = line.split("\t", -1);
        if (p.length != 4) {
            return null;
        }
        try {
            long ms = Long.parseLong(p[0].trim());
            List<String> frames = p[3].isEmpty() ? List.of() : List.of(p[3].split("\\|"));
            return new Entry(ms, new CrashFingerprint(p[1], p[2], frames));
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static String format(Entry e) {
        return e.millis() + "\t" + clean(e.fp().modId()) + "\t" + clean(e.fp().kind()) + "\t"
                + String.join("|", e.fp().topFrames().stream().map(CrashHistory::clean).toList()) + "\n";
    }

    private static String clean(String s) {
        return s.replace('\t', ' ').replace('\n', ' ').replace('\r', ' ').replace('|', '/');
    }

    private void rewrite() {
        try {
            StringBuilder sb = new StringBuilder();
            for (Entry e : entries) {
                sb.append(format(e));
            }
            Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
            Files.writeString(tmp, sb.toString(), StandardCharsets.UTF_8);
            Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException | RuntimeException e) {
            warnOnce("crash.log.historyFailed", e);
        }
    }

    /** How many entries equal to {@code f} happened within {@code window} up to now. */
    public synchronized int countWithin(CrashFingerprint f, Duration window) {
        long from = clock.millis() - window.toMillis();
        int n = 0;
        for (Entry e : entries) {
            if (e.millis() >= from && e.fp().equals(f)) {
                n++;
            }
        }
        return n;
    }

    /** Adds the fingerprint now: in memory first, then one appended line. */
    public synchronized void record(CrashFingerprint f) {
        Entry e = new Entry(clock.millis(), f);
        entries.add(e);
        try {
            Path parent = file.getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            Files.writeString(file, format(e), StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException | RuntimeException | OutOfMemoryError ex) {
            warnOnce("crash.log.historyFailed", ex);
        }
    }

    /** Warns once with staff text {@code key}; {0} is the error's class name. */
    private void warnOnce(String key, Throwable t) {
        if (!warned) {
            warned = true;
            try {
                warn.accept(texts.get(key, t == null ? "" : t.getClass().getSimpleName()));
            } catch (Throwable ignored) {
                // a failing warning sink must not matter
            }
        }
    }
}
