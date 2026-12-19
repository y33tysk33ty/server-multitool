package servermultitool.core.crash;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class CrashFilesTest {
    @TempDir Path tmp;

    private final List<String> warnings = new ArrayList<>();
    private static final servermultitool.core.text.Texts T = servermultitool.core.text.Texts.loadDefault();

    private CrashFiles files(Path dir) {
        return new CrashFiles(dir, T, warnings::add);
    }

    private static ModGuess guess() {
        return new ModGuess("some_mod", CrashConfidence.LIKELY, List.of("other", "third"),
                List.of(new StackTraceElement("a.B", "run", "B.java", 12),
                        new StackTraceElement("a.C", "<init>", null, -1)));
    }

    @Test
    void snapshotRoundTrips() {
        CrashFiles f = files(tmp.resolve("crash"));
        RollingSnapshot s = new RollingSnapshot(1234L, 19.5, 43.25, 100L, 200L,
                List.of("Alex", "Bo"), Optional.of("chunk 1,2 (zombie x40)"), 3600L);
        f.writeSnapshot(s);
        assertEquals(Optional.of(s), f.readSnapshot());
        RollingSnapshot bare = new RollingSnapshot(1L, 20, 1, 2, 3, List.of(), Optional.empty(), 0);
        f.writeSnapshot(bare);
        assertEquals(Optional.of(bare), f.readSnapshot());
        assertTrue(warnings.isEmpty());
    }

    @Test
    void notesRoundTrip() {
        CrashFiles f = files(tmp.resolve("crash"));
        CrashNote full = new CrashNote(99L, "CRASH", guess(), Optional.of("overworld 1 2 3"),
                Optional.of("5 zombies, 2 hoppers"), true);
        CrashNote bare = new CrashNote(7L, "FREEZE",
                new ModGuess("unknown", CrashConfidence.POSSIBLE, List.of(), List.of()),
                Optional.empty(), Optional.empty(), false);
        f.writeCrashNote(full);
        f.writeFreezeNote(bare);
        assertEquals(Optional.of(full), f.readCrashNote());
        assertEquals(Optional.of(bare), f.readFreezeNote());
        f.clearNotes();
        assertEquals(Optional.empty(), f.readCrashNote());
        assertEquals(Optional.empty(), f.readFreezeNote());
        assertTrue(warnings.isEmpty());
    }

    @Test
    void notesKeepOnlyFiveFrames() {
        CrashFiles f = files(tmp.resolve("crash"));
        List<StackTraceElement> many = new ArrayList<>();
        for (int i = 0; i < 8; i++) many.add(new StackTraceElement("c" + i, "m", "F.java", i));
        f.writeCrashNote(new CrashNote(1, "CRASH",
                new ModGuess("m", CrashConfidence.CERTAIN, List.of(), many),
                Optional.empty(), Optional.empty(), false));
        assertEquals(many.subList(0, 5), f.readCrashNote().orElseThrow().guess().topFrames());
    }

    @Test
    void markerLifecycle() {
        CrashFiles f = files(tmp.resolve("crash"));
        assertFalse(f.markerPresent());
        f.writeMarker();
        assertTrue(f.markerPresent());
        f.clearMarker();
        assertFalse(f.markerPresent());
    }

    @Test
    void missingFilesAreEmptyWithoutWarning() {
        CrashFiles f = files(tmp.resolve("nope"));
        assertEquals(Optional.empty(), f.readSnapshot());
        assertEquals(Optional.empty(), f.readCrashNote());
        assertEquals(Optional.empty(), f.readFreezeNote());
        assertTrue(warnings.isEmpty());
    }

    @Test
    void corruptFilesReadAsEmpty() throws IOException {
        Path dir = tmp.resolve("crash");
        Files.createDirectories(dir);
        CrashFiles f = files(dir);
        byte[] garbage = {(byte) 0xFF, (byte) 0xFE, 0, 1, 2, (byte) 0x80, '\\', 'u', 'Z'};
        String[] bad = {"garbage", "empty", "half", "badnumber", "badframe"};
        for (String kind : bad) {
            byte[] content = switch (kind) {
                case "garbage" -> garbage;
                case "empty" -> new byte[0];
                case "half" -> "formatVersion=1\ntimeMillis=12\ntps=2".getBytes();
                case "badnumber" -> ("formatVersion=1\ntimeMillis=abc\ntps=1\nmspt=1\nmemUsed=1\nmemMax=1\n"
                        + "players=\nuptimeSeconds=1\n").getBytes();
                default -> ("formatVersion=1\ntimeMillis=1\nkind=CRASH\nmodId=m\nconfidence=LIKELY\n"
                        + "runnersUp=\nframes=notaframe\nalertSent=false\n").getBytes();
            };
            warnings.clear();
            Files.write(dir.resolve("snapshot.properties"), content);
            Files.write(dir.resolve("crash-note.txt"), content);
            Files.write(dir.resolve("freeze-note.txt"), content);
            assertEquals(Optional.empty(), f.readSnapshot(), kind);
            assertEquals(1, warnings.size(), kind + " snapshot");
            assertEquals(Optional.empty(), f.readCrashNote(), kind);
            assertEquals(2, warnings.size(), kind + " crash note");
            assertEquals(Optional.empty(), f.readFreezeNote(), kind);
            assertEquals(3, warnings.size(), kind + " freeze note");
            assertEquals("Crash Detective ignored a damaged file, freeze-note.txt.", warnings.get(2));
        }
    }

    @Test
    void writeNeverThrowsOnReadOnlyDir() throws IOException {
        Path blocker = tmp.resolve("iAmAFile");
        Files.writeString(blocker, "x");
        CrashFiles f = files(blocker.resolve("crash"));
        RollingSnapshot s = new RollingSnapshot(1, 1, 1, 1, 1, List.of(), Optional.empty(), 1);
        f.writeMarker();
        f.writeSnapshot(s);
        f.writeCrashNote(new CrashNote(1, "CRASH", guess(), Optional.empty(), Optional.empty(), false));
        f.writeFreezeNote(new CrashNote(1, "FREEZE", guess(), Optional.empty(), Optional.empty(), false));
        f.clearMarker();
        f.clearNotes();
        assertFalse(f.markerPresent());
        assertEquals(Optional.empty(), f.readSnapshot());
        assertFalse(warnings.isEmpty());
        // staff text from en_us.json, naming the file and the error class, never a raw English sentence
        assertTrue(warnings.get(0).startsWith("Crash Detective could not save run.marker ("), warnings.get(0));
        assertTrue(warnings.stream().allMatch(w -> w.startsWith("Crash Detective ")), warnings.toString());
        assertTrue(f.writeSnapshot(s).isPresent(), "a failed snapshot write names its error");
    }

    @Test
    void noteKeepsItsCause() {
        CrashFiles f = files(tmp.resolve("crash"));
        CrashNote n = new CrashNote(5L, "CRASH", guess(), Optional.empty(), Optional.empty(), false,
                Optional.of("java.lang.IllegalStateException"));
        f.writeCrashNote(n);
        assertEquals(Optional.of(n), f.readCrashNote());
        assertEquals(Optional.empty(), new CrashNote(5L, "CRASH", guess(), Optional.empty(), Optional.empty(), false)
                .cause());
    }

    @Test
    void markerTimeIsReadBack() throws IOException {
        CrashFiles f = files(tmp.resolve("crash"));
        assertEquals(java.util.OptionalLong.empty(), f.markerTimeMillis());
        long before = System.currentTimeMillis();
        f.writeMarker();
        long t = f.markerTimeMillis().orElseThrow();
        assertTrue(t >= before && t <= System.currentTimeMillis());
        // unreadable content: falls back to the file's own time
        Files.writeString(tmp.resolve("crash").resolve("run.marker"), "garbage");
        Files.setLastModifiedTime(tmp.resolve("crash").resolve("run.marker"),
                java.nio.file.attribute.FileTime.fromMillis(1234L));
        assertEquals(1234L, f.markerTimeMillis().orElseThrow());
    }

    @Test
    void freezeNoteCanBeClearedAlone() {
        CrashFiles f = files(tmp.resolve("crash"));
        CrashNote n = new CrashNote(5L, "FREEZE", guess(), Optional.empty(), Optional.empty(), true);
        f.writeFreezeNote(n);
        f.writeCrashNote(n);
        f.clearFreezeNote();
        assertEquals(Optional.empty(), f.readFreezeNote());
        assertEquals(Optional.of(n), f.readCrashNote());
    }

    @Test
    void snapshotCanBeCleared() {
        CrashFiles f = files(tmp.resolve("crash"));
        f.writeSnapshot(new RollingSnapshot(1L, 20, 1, 2, 3, List.of(), Optional.empty(), 0));
        f.clearSnapshot();
        assertEquals(Optional.empty(), f.readSnapshot());
        assertTrue(warnings.isEmpty());
    }
}
