package servermultitool.core.crash;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.zip.GZIPOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import servermultitool.core.text.Texts;

class CrashLogsTest {
    private static final Texts T = Texts.loadDefault();
    @TempDir Path tmp;

    private static String lines(int from, int to) {
        StringBuilder sb = new StringBuilder();
        for (int i = from; i <= to; i++) {
            sb.append("line ").append(i).append('\n');
        }
        return sb.toString();
    }

    private static void gz(Path p, String content) throws IOException {
        try (OutputStream out = new GZIPOutputStream(Files.newOutputStream(p))) {
            out.write(content.getBytes(StandardCharsets.UTF_8));
        }
    }

    private static void age(Path p, long millis) throws IOException {
        Files.setLastModifiedTime(p, FileTime.fromMillis(millis));
    }

    @Test
    void lastLinesComeFromNewestRolledGz() throws IOException {
        Path logs = Files.createDirectories(tmp.resolve("logs"));
        gz(logs.resolve("2026-12-06-1.log.gz"), lines(1, 5));
        gz(logs.resolve("2026-12-07-1.log.gz"), lines(1, 50));
        Files.writeString(logs.resolve("latest.log"), "current run\n");
        Files.writeString(logs.resolve("debug.log"), "current debug\n");
        gz(logs.resolve("debug-1.log.gz"), "old debug\n");
        age(logs.resolve("2026-12-06-1.log.gz"), 1_000_000L);
        age(logs.resolve("2026-12-07-1.log.gz"), 2_000_000L);
        age(logs.resolve("debug-1.log.gz"), 3_000_000L);
        age(logs.resolve("latest.log"), 4_000_000L);
        age(logs.resolve("debug.log"), 4_000_000L);
        List<String> got = CrashLogs.lastLines(logs, 20, CrashLogs.MAX_READ_BYTES);
        assertEquals(20, got.size());
        assertEquals("line 31", got.get(0));
        assertEquals("line 50", got.get(19));
    }

    @Test
    void debugRollTyingWithMainRollIsIgnoredAndHigherNWins() throws IOException {
        Path logs = Files.createDirectories(tmp.resolve("logs2"));
        gz(logs.resolve("2026-12-07-6.log.gz"), "six");
        gz(logs.resolve("2026-12-07-7.log.gz"), "seven");
        gz(logs.resolve("2026-12-07-10.log.gz"), "ten");
        gz(logs.resolve("debug-1.log.gz"), "old debug");
        gz(logs.resolve("debug-2.log.gz"), "newer debug");
        for (String n : new String[] {"2026-12-07-6.log.gz", "2026-12-07-7.log.gz", "2026-12-07-10.log.gz",
                "debug-1.log.gz"}) {
            age(logs.resolve(n), 5_000_000L);
        }
        age(logs.resolve("debug-2.log.gz"), 6_000_000L);
        assertEquals(List.of("ten"), CrashLogs.lastLines(logs, 5, CrashLogs.MAX_READ_BYTES));
    }

    @Test
    void tieBetweenDatesPrefersNewerDate() throws IOException {
        Path logs = Files.createDirectories(tmp.resolve("logs3"));
        gz(logs.resolve("2026-12-06-9.log.gz"), "old");
        gz(logs.resolve("2026-12-07-1.log.gz"), "new");
        age(logs.resolve("2026-12-06-9.log.gz"), 5_000_000L);
        age(logs.resolve("2026-12-07-1.log.gz"), 5_000_000L);
        assertEquals(List.of("new"), CrashLogs.lastLines(logs, 5, CrashLogs.MAX_READ_BYTES));
    }

    private static byte[] gzBytes(String content) throws IOException {
        java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
        try (OutputStream out = new GZIPOutputStream(bo)) {
            out.write(content.getBytes(StandardCharsets.UTF_8));
        }
        return bo.toByteArray();
    }

    @Test
    void truncatedGzThatFinishesOnRetryGivesRealTail() throws IOException {
        Path logs = Files.createDirectories(tmp.resolve("pack1"));
        Path gzFile = logs.resolve("2026-12-07-1.log.gz");
        byte[] full = gzBytes(lines(1, 3000));
        Files.write(gzFile, java.util.Arrays.copyOf(full, full.length / 2));
        long[] now = {0};
        int[] sleeps = {0};
        CrashLogs.Tail t = CrashLogs.readTail(logs, 3, CrashLogs.MAX_READ_BYTES, CrashLogs.MAX_GZ_DECOMPRESSED_BYTES,
                () -> now[0], ms -> {
                    now[0] += ms;
                    if (++sleeps[0] == 2) {
                        try {
                            Files.write(gzFile, full);
                        } catch (IOException e) {
                            throw new RuntimeException(e);
                        }
                    }
                });
        assertEquals(List.of("line 2998", "line 2999", "line 3000"), t.lines());
        assertEquals(false, t.stillPacking());
        assertEquals(2, sleeps[0]);
    }

    @Test
    void gzThatStaysTruncatedGivesPartialTailAfterTheTimeLimit() throws IOException {
        Path logs = Files.createDirectories(tmp.resolve("pack2"));
        byte[] full = gzBytes(lines(1, 3000));
        Files.write(logs.resolve("2026-12-07-1.log.gz"), java.util.Arrays.copyOf(full, full.length / 2));
        long[] now = {0};
        CrashLogs.Tail t = CrashLogs.readTail(logs, 3, CrashLogs.MAX_READ_BYTES, CrashLogs.MAX_GZ_DECOMPRESSED_BYTES,
                () -> now[0], ms -> now[0] += ms);
        assertTrue(t.stillPacking());
        assertEquals(3, t.lines().size());
        assertTrue(now[0] <= CrashLogs.PACK_WAIT_MILLIS + 500, "waited " + now[0]);
        assertTrue(now[0] >= CrashLogs.PACK_WAIT_MILLIS, "waited " + now[0]);
    }

    @Test
    void plainLogDuringPackingIsUsed() throws IOException {
        Path logs = Files.createDirectories(tmp.resolve("pack3"));
        byte[] full = gzBytes(lines(1, 3000));
        Files.write(logs.resolve("2026-12-07-1.log.gz"), java.util.Arrays.copyOf(full, full.length / 2));
        Files.writeString(logs.resolve("2026-12-07-1.log"), lines(1, 3000));
        long[] now = {0};
        CrashLogs.Tail t = CrashLogs.readTail(logs, 2, CrashLogs.MAX_READ_BYTES, CrashLogs.MAX_GZ_DECOMPRESSED_BYTES,
                () -> now[0], ms -> now[0] += ms);
        assertEquals(List.of("line 2999", "line 3000"), t.lines());
        assertEquals(false, t.stillPacking());
        assertEquals(0, now[0]);
    }

    @Test
    void plainLogDeletedWhileBeingReadFallsBackToTheGz() throws IOException {
        Path logs = Files.createDirectories(tmp.resolve("race"));
        Path gzFile = logs.resolve("2026-12-07-1.log.gz");
        Path plain = logs.resolve("2026-12-07-1.log");
        gz(gzFile, lines(1, 50));
        Files.writeString(plain, lines(1, 50));
        age(gzFile, 1_000_000L);
        age(plain, 2_000_000L); // plain looks newer, so it is read first
        CrashLogs.Tail t = CrashLogs.readOnce(gzFile, 2, CrashLogs.MAX_READ_BYTES,
                CrashLogs.MAX_GZ_DECOMPRESSED_BYTES, (f, count, max) -> {
                    Files.deleteIfExists(f); // log4j finished the .gz and removed the plain file mid-read
                    throw new java.nio.file.NoSuchFileException(f.toString());
                });
        assertEquals(List.of("line 49", "line 50"), t.lines());
        assertEquals(false, t.stillPacking());
    }

    @Test
    void plainRolledLogIsReadFromItsTail() throws IOException {
        Path logs = Files.createDirectories(tmp.resolve("logs"));
        Files.writeString(logs.resolve("old.log"), lines(1, 100_000));
        List<String> got = CrashLogs.lastLines(logs, 20, 4096);
        assertEquals(20, got.size());
        assertEquals("line 100000", got.get(19));
    }

    @Test
    void gzOverTwoMegabytesCompressedStillGivesItsTail() throws IOException {
        Path logs = Files.createDirectories(tmp.resolve("logs"));
        // random content compresses badly: about 6 MB of text gives well over 2 MB compressed
        StringBuilder sb = new StringBuilder();
        java.util.Random r = new java.util.Random(1);
        int n = 400_000;
        for (int i = 0; i < n; i++) {
            sb.append(Long.toHexString(r.nextLong())).append(' ').append(i).append('\n');
        }
        Path f = logs.resolve("2026-12-07-1.log.gz");
        gz(f, sb.toString());
        assertTrue(Files.size(f) > CrashLogs.MAX_READ_BYTES, "compressed size " + Files.size(f));
        List<String> got = CrashLogs.lastLines(logs, 20, CrashLogs.MAX_READ_BYTES);
        assertEquals(20, got.size());
        assertTrue(got.get(19).endsWith(" " + (n - 1)), got.get(19));
        assertTrue(got.get(0).endsWith(" " + (n - 20)), got.get(0));
    }

    @Test
    void gzStopsAtTheDecompressedCapAndKeepsWhatItHas() throws IOException {
        Path logs = Files.createDirectories(tmp.resolve("logs"));
        gz(logs.resolve("2026-12-07-1.log.gz"), lines(1, 100_000));
        // "line 1\n".."line 9\n" are 7 bytes each: a 70-byte cap reads lines 1-10 and stops
        List<String> got = CrashLogs.lastLines(logs, 3, CrashLogs.MAX_READ_BYTES, 70);
        assertEquals(List.of("line 8", "line 9", "line 10"), got);
    }

    @Test
    void aGzBiggerThanTheCapSaysItsLinesAreNotTheLastOnes() throws IOException {
        Path logs = Files.createDirectories(tmp.resolve("logs"));
        gz(logs.resolve("2026-12-07-1.log.gz"), lines(1, 100_000));
        CrashLogs.Tail t = CrashLogs.readTail(logs, 3, CrashLogs.MAX_READ_BYTES, 70);
        assertTrue(t.tooBig());
        assertFalse(t.stillPacking());
    }

    @Test
    void aGzUnderTheCapIsNotTooBig() throws IOException {
        Path logs = Files.createDirectories(tmp.resolve("logs"));
        gz(logs.resolve("2026-12-07-1.log.gz"), lines(1, 10));
        // exactly the size of the text: everything was read, nothing was left out
        CrashLogs.Tail t = CrashLogs.readTail(logs, 3, CrashLogs.MAX_READ_BYTES, lines(1, 10).length());
        assertFalse(t.tooBig());
        assertEquals(List.of("line 8", "line 9", "line 10"), t.lines());
    }

    @Test
    void missingFolderGivesNothing() {
        assertEquals(List.of(), CrashLogs.lastLines(tmp.resolve("nope"), 20, CrashLogs.MAX_READ_BYTES));
    }

    @Test
    void newestVanillaReportAfterTheMarker() throws IOException {
        Path dir = Files.createDirectories(tmp.resolve("crash-reports"));
        Path old = Files.writeString(dir.resolve("crash-old-server.txt"), "x");
        Path a = Files.writeString(dir.resolve("crash-a-server.txt"), "x");
        Path b = Files.writeString(dir.resolve("crash-b-server.txt"), "x");
        age(old, 1_000L);
        age(a, 5_000L);
        age(b, 6_000L);
        assertEquals(Optional.of("crash-b-server.txt"), CrashLogs.newestReportSince(dir, 2_000L));
        assertEquals(Optional.empty(), CrashLogs.newestReportSince(dir, 7_000L));
        assertEquals(Optional.empty(), CrashLogs.newestReportSince(tmp.resolve("none"), 0L));
    }

    @Test
    void whereFromATickingBlockEntity() {
        List<String> cats = new ArrayList<>();
        cats.add("-- Head --\nThread: Server thread\nStacktrace:\n\tat a.b.C.d(C.java:1)");
        cats.add("-- Block entity being ticked --\nDetails:\n\tName: examplemachines:grinder // com.example.Grinder"
                + "\n\tBlock: Block{examplemachines:grinder}\n\tBlock location: World: (10,64,-20), Section: (at 10,0,12"
                + " in 0,4,-2; chunk contains blocks 0,-64,-32 to 15,319,-17), Region: (0,-1; contains chunks 0,-32 to"
                + " 31,-1, blocks 0,-64,-512 to 511,319,-1)\nStacktrace:\n\tat x.Y.z(Y.java:2)");
        cats.add("-- Affected level --\nDetails:\n\tAll players: 1 total\n\tLevel dimension: minecraft:overworld");
        CrashSpot s = CrashSpot.fromCategories(cats).orElseThrow();
        assertEquals("examplemachines:grinder", s.what());
        assertEquals("minecraft:overworld", s.dimension());
        assertEquals(10, s.x());
        assertEquals(64, s.y());
        assertEquals(-20, s.z());
        String d = s.describe(T);
        assertTrue(d.contains("examplemachines:grinder") && d.contains("Overworld 10/64/-20"), d);
    }

    @Test
    void whereFromATickingEntity() {
        List<String> cats = List.of("-- Entity being ticked --\nDetails:\n\tEntity Type: minecraft:zombie "
                + "(net.minecraft.world.entity.monster.Zombie)\n\tEntity ID: 12\n\tEntity's Exact location: 1.50, 70.00,"
                + " 2.50\n\tEntity's Block location: World: (1,70,2), Section: (at 1,6,2 in 0,4,0)");
        CrashSpot s = CrashSpot.fromCategories(cats).orElseThrow();
        assertEquals("minecraft:zombie", s.what());
        assertEquals("", s.dimension());
        assertEquals(70, s.y());
        assertTrue(s.describe(T).contains("1/70/2"), s.describe(T));
    }

    @Test
    void noWhereWithoutALocation() {
        assertEquals(Optional.empty(), CrashSpot.fromCategories(List.of("-- System Details --\nDetails:\n\tJava: 17")));
        assertEquals(Optional.empty(), CrashSpot.fromCategories(List.of()));
        assertEquals(Optional.empty(), CrashSpot.fromCategories(null));
    }
}
