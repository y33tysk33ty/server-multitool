package servermultitool.core.lag.fix;

/** The kinds of fix staff can be offered for a lag suspect. */
public enum FixKind {
    CLEAR_ITEMS,
    CULL_MOBS,
    TELEPORT,
    FREEZE_CHUNK,
    FREEZE_BLOCK_ENTITY;

    /** True for fixes that affect many things at once, or delete things for good, and so ask staff to confirm first. */
    public boolean needsConfirm() {
        return this == CLEAR_ITEMS || this == CULL_MOBS || this == FREEZE_CHUNK;
    }
}
