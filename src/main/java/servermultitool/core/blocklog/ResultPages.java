package servermultitool.core.blocklog;

import java.util.List;
import servermultitool.core.text.Texts;

/**
 * A finished lookup, split into pages of {@link ResultFormatter#PAGE_SIZE} result lines.
 *
 * @param lines every result line, newest first
 * @param truncated true when the lookup hit {@link ResultFormatter#MAX_ROWS}, so older records were left out
 */
public record ResultPages(List<ResultLine> lines, boolean truncated) {
    public ResultPages {
        lines = List.copyOf(lines);
    }

    /** Formats records fetched with a {@link ResultFormatter#MAX_ROWS} limit. */
    public static ResultPages from(List<BlockLogRecord> records, long nowMillis, Texts t) {
        return new ResultPages(ResultFormatter.entries(records, nowMillis, t),
                records.size() >= ResultFormatter.MAX_ROWS);
    }

    public boolean isEmpty() {
        return lines.isEmpty();
    }

    /** At least 1, so an empty result still has a page 1. */
    public int pageCount() {
        return Math.max(1, (lines.size() + ResultFormatter.PAGE_SIZE - 1) / ResultFormatter.PAGE_SIZE);
    }

    public boolean hasPage(int page) {
        return page >= 1 && page <= pageCount();
    }

    /** The lines of a 1-based page; empty when there is no such page. */
    public List<ResultLine> page(int page) {
        if (!hasPage(page)) {
            return List.of();
        }
        int from = (page - 1) * ResultFormatter.PAGE_SIZE;
        return lines.subList(Math.min(from, lines.size()), Math.min(from + ResultFormatter.PAGE_SIZE, lines.size()));
    }

    /** True on the last page of a truncated result, where the "narrow your search" line belongs. */
    public boolean truncatedOn(int page) {
        return truncated && page == pageCount();
    }
}
