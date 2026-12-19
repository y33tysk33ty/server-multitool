package servermultitool.core.blocklog;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import servermultitool.core.text.Ago;
import servermultitool.core.text.Texts;

/** The {@code /smt blocklog status} reply for a working Block Log. */
public final class StatusLines {
    private static final double BYTES_PER_MB = 1024.0 * 1024.0;

    private StatusLines() {
    }

    /**
     * {@code oldestMillis} is 0 when the log is empty. {@code contentsBytes} is what saved contents,
     * item details and undo data use; {@code contentsFull} is true when undo data alone fills
     * {@code contentsMaxMB}.
     */
    public static List<String> lines(Texts t, long count, long sizeBytes, long oldestMillis, long nowMillis,
            int queued, long dropped, long contentsBytes, int contentsMaxMB, boolean contentsFull) {
        String oldest = oldestMillis <= 0 ? t.get("blocklog.status.oldestNone")
                : Ago.compact(nowMillis - oldestMillis);
        List<String> lines = new ArrayList<>(List.of(
                t.get("blocklog.status.on"),
                t.get("blocklog.status.count", count),
                t.get("blocklog.status.size", mb(sizeBytes)),
                t.get("blocklog.status.oldest", oldest),
                t.get("blocklog.status.queue", queued, dropped),
                t.get("blocklog.status.contents", mb(contentsBytes), contentsMaxMB)));
        if (contentsFull) {
            lines.add(t.get("blocklog.status.contentsFull"));
        }
        return List.copyOf(lines);
    }

    private static String mb(long bytes) {
        return String.format(Locale.ROOT, "%.1f", bytes / BYTES_PER_MB);
    }
}
