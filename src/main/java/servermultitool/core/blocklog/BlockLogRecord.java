package servermultitool.core.blocklog;

/**
 * One logged event.
 *
 * @param target block/entity/item id, or the command name
 * @param amount item count or block count (1 by default)
 * @param detail block state string, weapon id, full command text, "ender" marker, or ""
 * @param extra the replaced block's state for a place, else ""
 * @param payload compressed saved contents or item details; null for none, and a zero-length array
 *     means "had contents, not kept"
 * @param payloadRule when the writer keeps the payload; not stored in the database
 * @param rollbackId the rollback that undid this record, or 0
 */
public record BlockLogRecord(
        long timeMillis,
        String world,
        int x,
        int y,
        int z,
        Actor actor,
        Action action,
        String target,
        int amount,
        String detail,
        String extra,
        byte[] payload,
        PayloadRule payloadRule,
        long rollbackId) {

    public BlockLogRecord {
        extra = extra == null ? "" : extra;
        payloadRule = payloadRule == null ? PayloadRule.NONE : payloadRule;
    }

    /** A record with no replaced block, no payload, and not rolled back (the 0.0.5 shape). */
    public BlockLogRecord(
            long timeMillis,
            String world,
            int x,
            int y,
            int z,
            Actor actor,
            Action action,
            String target,
            int amount,
            String detail) {
        this(timeMillis, world, x, y, z, actor, action, target, amount, detail, "", null, PayloadRule.NONE, 0);
    }
}
