package servermultitool.core.crash;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import servermultitool.testutil.TestClock;

class CrashHistoryTest {
    private static final servermultitool.core.text.Texts T = servermultitool.core.text.Texts.loadDefault();
    @TempDir Path dir;

    private static CrashFingerprint fp(String mod, String kind, String... frames) {
        return new CrashFingerprint(mod, kind, List.of(frames));
    }

    @Test
    void sameCrashTwiceCountsTwo() {
        TestClock clock = new TestClock();
        CrashHistory h = CrashHistory.load(dir.resolve("history.tsv"), clock, T, w -> { });
        CrashFingerprint f = fp("m", "java.lang.NullPointerException", "a.B#c");
        h.record(f);
        clock.advance(Duration.ofHours(1));
        h.record(f);
        assertEquals(2, h.countWithin(f, Duration.ofDays(7)));
    }

    @Test
    void differentTopFrameIsDifferentGroup() {
        CrashHistory h = CrashHistory.load(dir.resolve("h.tsv"), new TestClock(), T, w -> { });
        h.record(fp("m", "E", "a.B#c"));
        assertEquals(0, h.countWithin(fp("m", "E", "a.B#d"), Duration.ofDays(7)));
    }

    @Test
    void freezeAndCrashSameModAndFramesGroupTogetherOnlyWhenKindMatches() {
        CrashHistory h = CrashHistory.load(dir.resolve("h.tsv"), new TestClock(), T, w -> { });
        h.record(fp("m", "FREEZE", "a.B#c"));
        h.record(fp("m", "FREEZE", "a.B#c"));
        h.record(fp("m", "java.lang.Error", "a.B#c"));
        assertEquals(2, h.countWithin(fp("m", "FREEZE", "a.B#c"), Duration.ofDays(7)));
        assertEquals(1, h.countWithin(fp("m", "java.lang.Error", "a.B#c"), Duration.ofDays(7)));
    }

    @Test
    void oldEntriesOutsideWindowNotCounted() {
        TestClock clock = new TestClock();
        CrashHistory h = CrashHistory.load(dir.resolve("h.tsv"), clock, T, w -> { });
        CrashFingerprint f = fp("m", "E", "a.B#c");
        h.record(f);
        clock.advance(Duration.ofDays(8));
        h.record(f);
        assertEquals(1, h.countWithin(f, Duration.ofDays(7)));
    }

    @Test
    void persistsAndReloads() {
        TestClock clock = new TestClock();
        Path p = dir.resolve("sub").resolve("h.tsv");
        CrashFingerprint f = fp("m", "E", "a.B#c", "d.E#f", "g.H#i");
        CrashHistory.load(p, clock, T, w -> { }).record(f);
        CrashHistory again = CrashHistory.load(p, clock, T, w -> { });
        assertEquals(1, again.countWithin(f, Duration.ofDays(7)));
    }

    @Test
    void entriesOlderThanNinetyDaysPrunedOnLoad() throws IOException {
        TestClock clock = new TestClock();
        Path p = dir.resolve("h.tsv");
        long now = clock.millis();
        long old = now - Duration.ofDays(91).toMillis();
        long fresh = now - Duration.ofDays(2).toMillis();
        Files.writeString(p, old + "\tm\tE\ta.B#c\n" + fresh + "\tm\tE\ta.B#c\n");
        CrashHistory h = CrashHistory.load(p, clock, T, w -> { });
        assertEquals(1, h.countWithin(fp("m", "E", "a.B#c"), Duration.ofDays(365)));
    }

    @Test
    void garbageLinesSkippedWithOneWarning() throws IOException {
        TestClock clock = new TestClock();
        Path p = dir.resolve("h.tsv");
        Files.writeString(p, "junk\nnot\tenough\n" + clock.millis() + "\tm\tE\ta.B#c\nmore junk\n");
        List<String> warnings = new ArrayList<>();
        CrashHistory h = CrashHistory.load(p, clock, T, warnings::add);
        assertEquals(1, h.countWithin(fp("m", "E", "a.B#c"), Duration.ofDays(7)));
        assertEquals(1, warnings.size());
        assertEquals("Crash Detective skipped damaged lines in its crash history; repeats may be under-counted.",
                warnings.get(0));
    }

    @Test
    void historyIoFailureWarnsOnceNeverThrows() throws IOException {
        Path blocker = dir.resolve("file");
        Files.writeString(blocker, "x");
        List<String> warnings = new ArrayList<>();
        CrashHistory h = CrashHistory.load(blocker.resolve("h.tsv"), new TestClock(), T, warnings::add);
        CrashFingerprint f = fp("m", "E", "a.B#c");
        h.record(f);
        h.record(f);
        assertEquals(1, warnings.size());
        assertTrue(warnings.get(0).startsWith("Crash Detective could not read or save its crash history ("),
                warnings.get(0));
        assertEquals(2, h.countWithin(f, Duration.ofDays(7)));
        assertNotEquals(0, h.countWithin(f, Duration.ofDays(1)));
    }
}
