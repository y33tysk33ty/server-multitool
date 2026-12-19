package servermultitool.core.blocklog;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import org.junit.jupiter.api.Test;
import servermultitool.core.text.Texts;

class StatusLinesTest {
    private static final Texts T = Texts.loadDefault();
    private static final long NOW = 1_000_000_000L;

    @Test
    void showsCountSizeOldestAndQueue() {
        List<String> lines = StatusLines.lines(T, 12_345, 1_572_864, NOW - 3 * 86_400_000L, NOW, 7, 2, 12_897_485, 500, false);
        assertEquals(List.of(
                "Block Log status: on",
                "Records kept: 12345",
                "Database size: 1.5 MB",
                "Oldest record: 3d ago",
                "Waiting to be saved: 7; dropped because the queue was full: 2",
                "Saved contents: 12.3 MB of 500 MB"), lines);
    }

    @Test
    void emptyLogSaysNoRecordsYet() {
        List<String> lines = StatusLines.lines(T, 0, 0, 0, NOW, 0, 0, 0, 500, false);
        assertEquals("Database size: 0.0 MB", lines.get(2));
        assertEquals("Oldest record: none yet", lines.get(3));
    }

    @Test
    void sizeRoundsToOneDecimal() {
        assertEquals("Database size: 0.1 MB", StatusLines.lines(T, 1, 100_000, NOW, NOW, 0, 0, 0, 500, false).get(2));
    }

    @Test
    void fullContentsSayWhyNothingNewIsSaved() {
        List<String> lines = StatusLines.lines(T, 1, 0, NOW, NOW, 0, 0, 524_288_000L, 500, true);
        assertEquals("Saved contents: 500.0 MB of 500 MB", lines.get(5));
        assertEquals("Saved contents are full: undo data is using the space, so new contents aren't being saved.",
                lines.get(6));
        assertEquals(7, lines.size());
    }
}
