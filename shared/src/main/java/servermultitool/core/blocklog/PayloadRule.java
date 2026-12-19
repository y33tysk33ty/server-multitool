package servermultitool.core.blocklog;

/** When the writer keeps a record's payload. Used before insert; never stored. */
public enum PayloadRule {
    /** The record has nothing to keep. */
    NONE,
    /** Always kept (explosions). */
    ALWAYS,
    /** Kept unless the actor placed that block themselves. */
    IF_NOT_OWNER
}
