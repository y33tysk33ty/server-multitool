package servermultitool.core.crash;

import java.io.BufferedReader;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.stream.Stream;
import java.util.zip.GZIPInputStream;

/** Reads what the last run left in the server's own folders. Never throws; missing or unreadable gives nothing. */
public final class CrashLogs {
    /** At most this many bytes are read from a log file (compressed bytes for a {@code .gz}). */
    public static final long MAX_READ_BYTES = 2L * 1024 * 1024;
    /** A {@code .gz} log is streamed; reading stops after this many decompressed bytes. */
    public static final long MAX_GZ_DECOMPRESSED_BYTES = 64L * 1024 * 1024;

    private CrashLogs() {
    }

    /**
     * The last {@code count} lines of the previous run's log: the newest rolled file in {@code logsDir}
     * ({@code *.log.gz} or {@code *.log}), never {@code latest.log} (this run) or the debug log. A plain file is read
     * from its last {@code maxBytes}; a {@code .gz} is streamed from the start with a rolling buffer, stopping after
     * {@link #MAX_GZ_DECOMPRESSED_BYTES} of log text (keeping the tail read so far).
     */
    public static List<String> lastLines(Path logsDir, int count, long maxBytes) {
        return lastLines(logsDir, count, maxBytes, MAX_GZ_DECOMPRESSED_BYTES);
    }

    /** As above, with the decompressed-bytes cap for a {@code .gz} given (for tests). */
    static List<String> lastLines(Path logsDir, int count, long maxBytes, long maxGzBytes) {
        return readTail(logsDir, count, maxBytes, maxGzBytes).lines();
    }

    /** The tail plus whether it may be cut short because the rolled log was still being compressed. */
    public record Tail(List<String> lines, boolean stillPacking, boolean tooBig) {
        /** A tail that was read to the end (or not at all). */
        public Tail(List<String> lines, boolean stillPacking) {
            this(lines, stillPacking, false);
        }
    }

    /** How long a rolled {@code .gz} that is still being written is waited for. */
    public static final long PACK_WAIT_MILLIS = 10_000;
    private static final long PACK_RETRY_MILLIS = 500;

    /** As {@link #lastLines}, waiting up to {@link #PACK_WAIT_MILLIS} for a half-written {@code .gz} to finish. */
    public static Tail readTail(Path logsDir, int count, long maxBytes) {
        return readTail(logsDir, count, maxBytes, MAX_GZ_DECOMPRESSED_BYTES);
    }

    static Tail readTail(Path logsDir, int count, long maxBytes, long maxGzBytes) {
        return readTail(logsDir, count, maxBytes, maxGzBytes, System::currentTimeMillis, ms -> {
            try {
                Thread.sleep(ms);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
    }

    /** As above with an injectable clock and sleeper (for tests). Never throws. */
    static Tail readTail(Path logsDir, int count, long maxBytes, long maxGzBytes,
                         java.util.function.LongSupplier clock, java.util.function.LongConsumer sleeper) {
        try {
            long deadline = clock.getAsLong() + PACK_WAIT_MILLIS;
            Tail last = new Tail(List.of(), false);
            while (true) {
                Optional<Path> newest = newestRolledLog(logsDir);
                if (newest.isEmpty() || count <= 0) {
                    return new Tail(List.of(), false);
                }
                last = readOnce(newest.get(), count, maxBytes, maxGzBytes);
                if (!last.stillPacking() || clock.getAsLong() >= deadline) {
                    return last;
                }
                sleeper.accept(PACK_RETRY_MILLIS);
            }
        } catch (Throwable t) {
            return new Tail(List.of(), false);
        }
    }

    /** Reads the last lines of a plain log; a seam so tests can make the read fail. */
    @FunctionalInterface
    interface PlainReader {
        List<String> read(Path f, int count, long maxBytes) throws IOException;
    }

    private static Tail readOnce(Path f, int count, long maxBytes, long maxGzBytes) throws IOException {
        return readOnce(f, count, maxBytes, maxGzBytes, CrashLogs::tailPlain);
    }

    static Tail readOnce(Path f, int count, long maxBytes, long maxGzBytes, PlainReader plainReader)
            throws IOException {
        String name = f.getFileName().toString();
        if (!name.toLowerCase(Locale.ROOT).endsWith(".gz")) {
            return new Tail(plainReader.read(f, count, maxBytes), false);
        }
        // log4j leaves the plain file of the same name until the .gz is finished, then deletes it: it can vanish
        // at any moment here, so a failed plain read falls back to the .gz
        Path plain = f.resolveSibling(name.substring(0, name.length() - 3));
        boolean plainThere = Files.isRegularFile(plain);
        if (plainThere) {
            try {
                if (Files.getLastModifiedTime(plain).toMillis() > Files.getLastModifiedTime(f).toMillis()) {
                    return new Tail(plainReader.read(plain, count, maxBytes), false);
                }
            } catch (IOException gone) {
                plainThere = false;
            }
        }
        boolean[] cut = new boolean[2];
        List<String> lines = tailGz(f, count, maxGzBytes, cut);
        if (!cut[0]) {
            // cut[1]: the log is bigger than the cap, so these are not its last lines
            return new Tail(lines, false, cut[1]);
        }
        if (plainThere) {
            try {
                return new Tail(plainReader.read(plain, count, maxBytes), false);
            } catch (IOException gone) {
                // the .gz is still being finished: wait for it
            }
        }
        return new Tail(lines, true);
    }

    /** The name of the newest file in {@code crashReportsDir} changed after {@code sinceMillis}. */
    public static Optional<String> newestReportSince(Path crashReportsDir, long sinceMillis) {
        try {
            if (!Files.isDirectory(crashReportsDir)) {
                return Optional.empty();
            }
            Path best = null;
            long bestTime = Long.MIN_VALUE;
            try (Stream<Path> files = Files.list(crashReportsDir)) {
                for (Path p : (Iterable<Path>) files::iterator) {
                    if (!Files.isRegularFile(p)) {
                        continue;
                    }
                    long m = Files.getLastModifiedTime(p).toMillis();
                    if (m > sinceMillis && m > bestTime) {
                        best = p;
                        bestTime = m;
                    }
                }
            }
            return best == null ? Optional.empty() : Optional.of(best.getFileName().toString());
        } catch (Throwable t) {
            return Optional.empty();
        }
    }

    private static Optional<Path> newestRolledLog(Path logsDir) throws IOException {
        if (logsDir == null || !Files.isDirectory(logsDir)) {
            return Optional.empty();
        }
        Path best = null;
        long bestTime = Long.MIN_VALUE;
        String bestName = "";
        try (Stream<Path> files = Files.list(logsDir)) {
            for (Path p : (Iterable<Path>) files::iterator) {
                String n = p.getFileName().toString().toLowerCase(Locale.ROOT);
                boolean log = n.endsWith(".log") || n.endsWith(".log.gz");
                if (!log || n.equals("latest.log") || n.startsWith("debug") || !Files.isRegularFile(p)) {
                    continue;
                }
                long m = Files.getLastModifiedTime(p).toMillis();
                if (m > bestTime || (m == bestTime && rollOrder(n).compareTo(rollOrder(bestName)) > 0)) {
                    best = p;
                    bestTime = m;
                    bestName = n;
                }
            }
        }
        return Optional.ofNullable(best);
    }

    /** Sort key for a tie in mtime: {@code YYYY-MM-DD} then {@code N} (zero padded); other names sort first. */
    private static String rollOrder(String name) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("^(\\d{4}-\\d{2}-\\d{2})-(\\d+)\\.log(\\.gz)?$")
                .matcher(name);
        if (!m.matches()) {
            return "";
        }
        return m.group(1) + "-" + String.format("%09d", Long.parseLong(m.group(2).length() > 9 ? "999999999" : m.group(2)));
    }

    private static List<String> tailPlain(Path f, int count, long maxBytes) throws IOException {
        try (RandomAccessFile raf = new RandomAccessFile(f.toFile(), "r")) {
            long len = raf.length();
            long from = Math.max(0, len - Math.max(0, maxBytes));
            byte[] buf = new byte[(int) (len - from)];
            raf.seek(from);
            raf.readFully(buf);
            String text = new String(buf, StandardCharsets.UTF_8);
            String[] all = text.split("\r?\n", -1);
            int start = from > 0 ? 1 : 0; // the first piece may be the end of a cut line
            Deque<String> keep = new ArrayDeque<>();
            for (int i = start; i < all.length; i++) {
                if (i == all.length - 1 && all[i].isEmpty()) {
                    break; // trailing newline
                }
                keep.addLast(all[i]);
                if (keep.size() > count) {
                    keep.removeFirst();
                }
            }
            return new ArrayList<>(keep);
        }
    }

    /**
     * Streams the whole file, keeping only the last {@code count} lines; stops after {@code maxDecompressed} bytes
     * of log text and keeps whatever tail it has by then (also when the file turns out damaged part-way).
     */
    private static List<String> tailGz(Path f, int count, long maxDecompressed, boolean[] cut) throws IOException {
        Deque<String> keep = new ArrayDeque<>();
        try (Bounded gz = new Bounded(new GZIPInputStream(Files.newInputStream(f)), maxDecompressed);
             BufferedReader r = new BufferedReader(new InputStreamReader(gz, StandardCharsets.UTF_8))) {
            for (String line = r.readLine(); line != null; line = r.readLine()) {
                keep.addLast(line);
                if (keep.size() > count) {
                    keep.removeFirst();
                }
            }
            cut[1] = gz.moreLeft();
        } catch (IOException | RuntimeException damaged) {
            cut[0] = true; // keep what was read so far; the caller may wait and read again
        }
        return new ArrayList<>(keep);
    }

    /** Stops reading after a fixed number of bytes (the file could grow while it is read). */
    private static final class Bounded extends FilterInputStream {
        private long left;
        private boolean checked;
        private boolean moreLeft;

        Bounded(InputStream in, long limit) {
            super(in);
            this.left = limit;
        }

        /** True when the limit stopped the reading while the stream still had more. */
        boolean moreLeft() {
            return moreLeft;
        }

        private int atLimit() throws IOException {
            if (!checked) {
                checked = true;
                moreLeft = super.read() >= 0;
            }
            return -1;
        }

        @Override
        public int read() throws IOException {
            if (left <= 0) {
                return atLimit();
            }
            int b = super.read();
            if (b >= 0) {
                left--;
            }
            return b;
        }

        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            if (left <= 0) {
                return atLimit();
            }
            int n = super.read(b, off, (int) Math.min(len, left));
            if (n > 0) {
                left -= n;
            }
            return n;
        }
    }
}
