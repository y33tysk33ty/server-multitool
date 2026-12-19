package servermultitool.core.report;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Writes, lists, reads and prunes report files. Only files named like its own reports are listed, read or
 * deleted. Never throws; warns once per outage.
 */
public final class ReportStore {
    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss");
    private static final int STAMP_LENGTH = 19;
    private static final Pattern CLASH_SUFFIX = Pattern.compile("-(\\d+)\\.txt$");
    /** Names this store writes: {@code yyyy-MM-dd_HH-mm-ss_<moduleId>(-N)?.txt}. Anything else is left alone. */
    private static final Pattern REPORT_NAME =
            Pattern.compile("\\d{4}-\\d{2}-\\d{2}_\\d{2}-\\d{2}-\\d{2}_[^/\\\\]+\\.txt");
    private static final Comparator<String> NEWEST_FIRST = Comparator
            .comparing((String n) -> stampOf(n)).reversed()
            .thenComparing(Comparator.comparingInt(ReportStore::clashOf).reversed())
            .thenComparing(Comparator.<String>naturalOrder().reversed());

    private final Path dir;
    private final Clock clock;
    private final int maxCount;
    private final Duration maxAge;
    private final Consumer<String> warn;
    private boolean failing;

    public ReportStore(Path dir, Clock clock, int maxCount, Duration maxAge, Consumer<String> warn) {
        this.dir = dir;
        this.clock = clock;
        this.maxCount = maxCount;
        this.maxAge = maxAge;
        this.warn = warn;
    }

    public synchronized Optional<Path> write(String moduleId, String content) {
        try {
            Files.createDirectories(dir);
            String base = STAMP.format(LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC)) + "_" + moduleId;
            Path target = null;
            for (int n = 1; target == null; n++) {
                Path candidate = dir.resolve(base + (n == 1 ? "" : "-" + n) + ".txt");
                try {
                    Files.createFile(candidate);
                    target = candidate;
                } catch (FileAlreadyExistsException clash) {
                    // try the next suffix
                }
            }
            Files.writeString(target, content, StandardCharsets.UTF_8);
            recovered();
            prune();
            return Optional.of(target);
        } catch (IOException | RuntimeException e) {
            failed("write", e);
            return Optional.empty();
        }
    }

    public synchronized List<String> listNewest(int limit) {
        try {
            List<String> names = allNames();
            names.sort(NEWEST_FIRST);
            recovered();
            return List.copyOf(names.subList(0, Math.min(Math.max(limit, 0), names.size())));
        } catch (IOException | RuntimeException e) {
            failed("list", e);
            return List.of();
        }
    }

    /** Returns the content only for the name of a report that is kept here; anything else is empty. */
    public synchronized Optional<String> read(String name) {
        if (name == null || !listNewest(Integer.MAX_VALUE).contains(name)) {
            return Optional.empty();
        }
        try {
            return Optional.of(Files.readString(dir.resolve(name), StandardCharsets.UTF_8));
        } catch (IOException | RuntimeException e) {
            failed("read", e);
            return Optional.empty();
        }
    }

    public synchronized void prune() {
        try {
            List<String> names = allNames();
            names.sort(NEWEST_FIRST);
            LocalDateTime cutoff = LocalDateTime.ofInstant(clock.instant().minus(maxAge), ZoneOffset.UTC);
            List<String> keep = new ArrayList<>();
            for (String name : names) {
                if (isOlder(name, cutoff)) {
                    Files.deleteIfExists(dir.resolve(name));
                } else {
                    keep.add(name);
                }
            }
            for (int i = Math.max(maxCount, 0); i < keep.size(); i++) {
                Files.deleteIfExists(dir.resolve(keep.get(i)));
            }
            recovered();
        } catch (IOException | RuntimeException e) {
            failed("prune", e);
        }
    }

    private List<String> allNames() throws IOException {
        if (!Files.isDirectory(dir)) {
            return new ArrayList<>();
        }
        try (Stream<Path> files = Files.list(dir)) {
            return files.filter(Files::isRegularFile)
                    .map(p -> p.getFileName().toString())
                    .filter(n -> REPORT_NAME.matcher(n).matches())
                    .collect(java.util.stream.Collectors.toCollection(ArrayList::new));
        }
    }

    private static boolean isOlder(String name, LocalDateTime cutoff) {
        try {
            return LocalDateTime.parse(stampOf(name), STAMP).isBefore(cutoff);
        } catch (RuntimeException notOurs) {
            return false;
        }
    }

    private static String stampOf(String name) {
        return name.length() >= STAMP_LENGTH ? name.substring(0, STAMP_LENGTH) : "";
    }

    private static int clashOf(String name) {
        Matcher m = CLASH_SUFFIX.matcher(name);
        return m.find() ? Integer.parseInt(m.group(1)) : 1;
    }

    private void recovered() {
        failing = false;
    }

    private void failed(String what, Exception e) {
        if (!failing) {
            failing = true;
            warn.accept("Report store could not " + what + " in " + dir.getFileName() + ": "
                    + e.getClass().getSimpleName());
        }
    }
}
