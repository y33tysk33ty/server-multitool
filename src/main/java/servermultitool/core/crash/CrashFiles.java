package servermultitool.core.crash;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Properties;
import java.util.function.Consumer;
import java.util.function.Function;
import servermultitool.core.text.Texts;

/**
 * The crash files under {@code servermultitool/crash/}. Plain {@code key=value} (UTF-8), written atomically.
 * No public method throws; a corrupt file reads as empty with one warning. Warnings are staff text from
 * {@code Texts} ({@code crash.log.file*}).
 */
public final class CrashFiles {
    static final int MAX_FRAMES = 5;
    private static final String VERSION = "1";

    private final Path dir;
    private final Texts texts;
    private final Consumer<String> warn;

    public CrashFiles(Path dir, Texts texts, Consumer<String> warn) {
        this.dir = dir;
        this.texts = texts;
        this.warn = warn;
    }

    // ---- marker ----

    public void writeMarker() {
        try {
            atomicWrite("run.marker", Long.toString(System.currentTimeMillis()) + "\n");
        } catch (Throwable t) {
            warnSafe("crash.log.fileWriteFailed", "run.marker", t);
        }
    }

    public boolean markerPresent() {
        try {
            return Files.exists(dir.resolve("run.marker"));
        } catch (Throwable t) {
            return false;
        }
    }

    public void clearMarker() {
        delete("run.marker");
    }

    /** When the marker was written: its content, else the file's own time; empty without a marker. */
    public OptionalLong markerTimeMillis() {
        try {
            Path f = dir.resolve("run.marker");
            if (!Files.exists(f)) {
                return OptionalLong.empty();
            }
            try {
                String s = Files.readString(f, StandardCharsets.UTF_8).trim();
                return OptionalLong.of(Long.parseLong(s));
            } catch (IOException | RuntimeException bad) {
                return OptionalLong.of(Files.getLastModifiedTime(f).toMillis());
            }
        } catch (Throwable t) {
            return OptionalLong.empty();
        }
    }

    // ---- snapshot ----

    /** Saves the snapshot; on failure warns and returns the error's class name (empty when saved). */
    public Optional<String> writeSnapshot(RollingSnapshot s) {
        try {
            Properties p = new Properties();
            p.setProperty("formatVersion", VERSION);
            p.setProperty("timeMillis", Long.toString(s.timeMillis()));
            p.setProperty("tps", Double.toString(s.tps()));
            p.setProperty("mspt", Double.toString(s.mspt()));
            p.setProperty("memUsed", Long.toString(s.memUsed()));
            p.setProperty("memMax", Long.toString(s.memMax()));
            p.setProperty("players", String.join("|", s.players()));
            s.hotspot().ifPresent(h -> p.setProperty("hotspot", h));
            p.setProperty("uptimeSeconds", Long.toString(s.uptimeSeconds()));
            atomicWrite("snapshot.properties", render(p));
            return Optional.empty();
        } catch (Throwable t) {
            warnSafe("crash.log.fileWriteFailed", "snapshot.properties", t);
            return Optional.of(errorName(t));
        }
    }

    /** Removes the last run's snapshot, so a new run never explains itself with an old picture. */
    public void clearSnapshot() {
        delete("snapshot.properties");
    }

    public Optional<RollingSnapshot> readSnapshot() {
        return read("snapshot.properties", p -> {
            requireVersion(p);
            return new RollingSnapshot(
                    Long.parseLong(req(p, "timeMillis")),
                    Double.parseDouble(req(p, "tps")),
                    Double.parseDouble(req(p, "mspt")),
                    Long.parseLong(req(p, "memUsed")),
                    Long.parseLong(req(p, "memMax")),
                    split(req(p, "players")),
                    Optional.ofNullable(p.getProperty("hotspot")),
                    Long.parseLong(req(p, "uptimeSeconds")));
        });
    }

    // ---- notes ----

    public void writeCrashNote(CrashNote n) {
        writeNote("crash-note.txt", n);
    }

    public void writeFreezeNote(CrashNote n) {
        writeNote("freeze-note.txt", n);
    }

    public Optional<CrashNote> readCrashNote() {
        return read("crash-note.txt", CrashFiles::parseNote);
    }

    public Optional<CrashNote> readFreezeNote() {
        return read("freeze-note.txt", CrashFiles::parseNote);
    }

    public void clearNotes() {
        delete("crash-note.txt");
        clearFreezeNote();
    }

    /** Removes only the freeze note, for a freeze that recovered. */
    public void clearFreezeNote() {
        delete("freeze-note.txt");
    }

    private void writeNote(String file, CrashNote n) {
        try {
            Properties p = new Properties();
            p.setProperty("formatVersion", VERSION);
            p.setProperty("timeMillis", Long.toString(n.timeMillis()));
            p.setProperty("kind", n.kind());
            ModGuess g = n.guess();
            p.setProperty("modId", g.modId());
            p.setProperty("confidence", g.confidence().name());
            p.setProperty("runnersUp", String.join("|", g.runnersUp()));
            List<String> frames = new ArrayList<>();
            for (StackTraceElement e : g.topFrames()) {
                if (frames.size() >= MAX_FRAMES) {
                    break;
                }
                frames.add(e.getClassName() + "#" + e.getMethodName() + "#"
                        + (e.getFileName() == null ? "" : e.getFileName()) + "#" + e.getLineNumber());
            }
            p.setProperty("frames", String.join("|", frames));
            n.where().ifPresent(w -> p.setProperty("where", w));
            n.nearbyCounts().ifPresent(c -> p.setProperty("nearbyCounts", c));
            p.setProperty("alertSent", Boolean.toString(n.alertSent()));
            n.cause().ifPresent(c -> p.setProperty("cause", c));
            atomicWrite(file, render(p));
        } catch (Throwable t) {
            warnSafe("crash.log.fileWriteFailed", file, t);
        }
    }

    private static CrashNote parseNote(Properties p) {
        requireVersion(p);
        List<StackTraceElement> frames = new ArrayList<>();
        for (String f : split(req(p, "frames"))) {
            String[] parts = f.split("#", -1);
            if (parts.length != 4 || parts[0].isEmpty() || parts[1].isEmpty()) {
                throw new IllegalArgumentException("bad frame");
            }
            frames.add(new StackTraceElement(parts[0], parts[1], parts[2].isEmpty() ? null : parts[2],
                    Integer.parseInt(parts[3])));
        }
        String alert = req(p, "alertSent");
        if (!alert.equals("true") && !alert.equals("false")) {
            throw new IllegalArgumentException("bad boolean");
        }
        ModGuess g = new ModGuess(req(p, "modId"), CrashConfidence.valueOf(req(p, "confidence")),
                split(req(p, "runnersUp")), frames);
        return new CrashNote(Long.parseLong(req(p, "timeMillis")), req(p, "kind"), g,
                Optional.ofNullable(p.getProperty("where")), Optional.ofNullable(p.getProperty("nearbyCounts")),
                Boolean.parseBoolean(alert), Optional.ofNullable(p.getProperty("cause")));
    }

    // ---- helpers ----

    private static void requireVersion(Properties p) {
        req(p, "formatVersion");
    }

    private static String req(Properties p, String key) {
        String v = p.getProperty(key);
        if (v == null) {
            throw new IllegalArgumentException("missing " + key);
        }
        return v;
    }

    private static List<String> split(String v) {
        if (v.isEmpty()) {
            return List.of();
        }
        return List.of(v.split("\\|", -1));
    }

    private static String render(Properties p) throws IOException {
        java.io.StringWriter w = new java.io.StringWriter();
        p.store(w, null);
        return w.toString();
    }

    private <T> Optional<T> read(String file, Function<Properties, T> parse) {
        try {
            Path f = dir.resolve(file);
            if (!Files.exists(f)) {
                return Optional.empty();
            }
            try {
                Properties p = new Properties();
                try (InputStream in = Files.newInputStream(f);
                     Reader r = new java.io.InputStreamReader(in, StandardCharsets.UTF_8)) {
                    p.load(r);
                }
                return Optional.of(parse.apply(p));
            } catch (IOException | RuntimeException e) {
                warnSafe("crash.log.fileUnreadable", file, null);
                return Optional.empty();
            }
        } catch (Throwable t) {
            warnSafe("crash.log.fileUnreadable", file, null);
            return Optional.empty();
        }
    }

    private void atomicWrite(String file, String content) throws IOException {
        Files.createDirectories(dir);
        Path target = dir.resolve(file);
        Path tmp = dir.resolve(file + ".tmp");
        try (OutputStream out = Files.newOutputStream(tmp);
             Writer w = new java.io.OutputStreamWriter(out, StandardCharsets.UTF_8)) {
            w.write(content);
        }
        try {
            Files.move(tmp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private void delete(String file) {
        try {
            Files.deleteIfExists(dir.resolve(file));
        } catch (Throwable t) {
            warnSafe("crash.log.fileRemoveFailed", file, t);
        }
    }

    private static String errorName(Throwable t) {
        try {
            return t.getClass().getSimpleName();
        } catch (Throwable ignored) {
            return "error";
        }
    }

    /** Warns with staff text {@code key}: {0} the file, {1} the error's class name. */
    private void warnSafe(String key, String file, Throwable t) {
        try {
            warn.accept(texts.get(key, file, t == null ? "" : errorName(t)));
        } catch (Throwable ignored) {
            // never throw into a crash path
        }
    }
}
