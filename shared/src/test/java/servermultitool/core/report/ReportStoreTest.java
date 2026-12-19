package servermultitool.core.report;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.format.DateTimeFormatter;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ReportStoreTest {
    private static Clock at(String instant) {
        return Clock.fixed(Instant.parse(instant), ZoneOffset.UTC);
    }

    private final Clock clock = at("2026-12-05T16:00:00Z");

    @TempDir
    Path temp;

    private ReportStore store(Clock c, int max, Duration age, List<String> warnings) {
        return new ReportStore(temp.resolve("reports"), c, max, age, warnings::add);
    }

    @Test
    void namesByTimeAndModule() throws Exception {
        Optional<Path> p = store(clock, 10, Duration.ofDays(30), new ArrayList<>()).write("lag_detective", "hello");
        assertEquals("2026-12-05_16-00-00_lag_detective.txt", p.orElseThrow().getFileName().toString());
        assertEquals("hello", Files.readString(p.get()));
    }

    @Test
    void clashGetsSuffix() {
        ReportStore s = store(clock, 10, Duration.ofDays(30), new ArrayList<>());
        s.write("m", "1");
        assertEquals("2026-12-05_16-00-00_m-2.txt", s.write("m", "2").orElseThrow().getFileName().toString());
        assertEquals("2026-12-05_16-00-00_m-3.txt", s.write("m", "3").orElseThrow().getFileName().toString());
    }

    @Test
    void prunesByCountKeepingNewest() {
        List<String> names = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            ReportStore s = store(at("2026-12-05T16:00:0" + i + "Z"), 3, Duration.ofDays(30), new ArrayList<>());
            names.add(s.write("m", "x").orElseThrow().getFileName().toString());
        }
        List<String> left = store(clock, 3, Duration.ofDays(30), new ArrayList<>()).listNewest(10);
        assertEquals(List.of(names.get(4), names.get(3), names.get(2)), left);
    }

    @Test
    void prunesByAge() {
        store(at("2026-10-01T00:00:00Z"), 10, Duration.ofDays(30), new ArrayList<>()).write("old", "x");
        store(at("2026-11-20T00:00:00Z"), 10, Duration.ofDays(30), new ArrayList<>()).write("new", "x");
        store(clock, 10, Duration.ofDays(30), new ArrayList<>()).prune();
        List<String> left = store(clock, 10, Duration.ofDays(30), new ArrayList<>()).listNewest(10);
        assertEquals(List.of("2026-11-20_00-00-00_new.txt"), left);
    }

    @Test
    void foreignFilesAreNeverPrunedOrListed() throws Exception {
        Path reports = Files.createDirectories(temp.resolve("reports"));
        Files.writeString(reports.resolve("notes.txt"), "mine");
        Files.writeString(reports.resolve("2026-01-01_00-00-00.txt"), "also mine");
        ReportStore s = store(clock, 1, Duration.ofDays(30), new ArrayList<>());
        s.write("a", "x");
        s.write("b", "x");
        assertEquals(List.of("2026-12-05_16-00-00_b.txt"), s.listNewest(10));
        assertEquals("mine", Files.readString(reports.resolve("notes.txt")));
        assertEquals("also mine", Files.readString(reports.resolve("2026-01-01_00-00-00.txt")));
        assertTrue(s.read("notes.txt").isEmpty());
    }

    @Test
    void readFindsAnOldReportBeyondTheNewestThousand() throws Exception {
        Path dir = Files.createDirectories(temp.resolve("reports"));
        // 1,100 kept reports (maxCount 2,000): the oldest is number 1,100 from the top
        for (int i = 0; i < 1100; i++) {
            Instant t = Instant.parse("2026-12-01T00:00:00Z").plusSeconds(i);
            String name = DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss").withZone(ZoneOffset.UTC).format(t)
                    + "_m.txt";
            Files.writeString(dir.resolve(name), "report " + i);
        }
        ReportStore s = store(clock, 2000, Duration.ofDays(30), new ArrayList<>());
        assertEquals(Optional.of("report 0"), s.read("2026-12-01_00-00-00_m.txt"));
    }

    @Test
    void listNewestOrder() {
        store(at("2026-12-05T10:00:00Z"), 10, Duration.ofDays(30), new ArrayList<>()).write("a", "x");
        store(at("2026-12-05T12:00:00Z"), 10, Duration.ofDays(30), new ArrayList<>()).write("b", "x");
        ReportStore s = store(at("2026-12-05T11:00:00Z"), 10, Duration.ofDays(30), new ArrayList<>());
        s.write("c", "x");
        s.write("c", "x");
        assertEquals(List.of("2026-12-05_12-00-00_b.txt", "2026-12-05_11-00-00_c-2.txt",
                "2026-12-05_11-00-00_c.txt", "2026-12-05_10-00-00_a.txt"), s.listNewest(10));
        assertEquals(2, s.listNewest(2).size());
    }

    @Test
    void unwritableDirReturnsEmptyAndWarns() throws Exception {
        Path blocker = Files.writeString(temp.resolve("blocker"), "x");
        List<String> warnings = new ArrayList<>();
        ReportStore s = new ReportStore(blocker.resolve("reports"), clock, 3, Duration.ofDays(1), warnings::add);
        assertTrue(s.write("m", "x").isEmpty());
        assertTrue(s.write("m", "x").isEmpty());
        assertEquals(1, warnings.size());
    }

    @Test
    void readRejectsPathTricks() throws Exception {
        ReportStore s = store(clock, 10, Duration.ofDays(30), new ArrayList<>());
        String name = s.write("m", "content").orElseThrow().getFileName().toString();
        Files.writeString(temp.resolve("secret.txt"), "secret");
        Files.createDirectories(temp.resolve("reports/sub"));
        Files.writeString(temp.resolve("reports/sub/a.txt"), "nested");
        assertTrue(s.read("../secret.txt").isEmpty());
        assertTrue(s.read("..\\x.txt").isEmpty());
        assertTrue(s.read("sub/a.txt").isEmpty());
        assertTrue(s.read("nope.txt").isEmpty());
        assertTrue(s.read(null).isEmpty());
        assertEquals(Optional.of("content"), s.read(name));
    }
}
