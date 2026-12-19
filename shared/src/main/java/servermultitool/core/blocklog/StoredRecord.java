package servermultitool.core.blocklog;

/**
 * A record as read back from the database, with its row id.
 *
 * @param hasPayload saved contents or item details are kept for it (read with {@link BlockLogStore#payload})
 * @param payloadDropped it had contents, but they were not kept or were trimmed to stay under the cap
 */
public record StoredRecord(long id, BlockLogRecord record, boolean hasPayload, boolean payloadDropped) {}
