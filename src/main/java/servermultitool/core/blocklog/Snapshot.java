package servermultitool.core.blocklog;

/**
 * What a spot held just before a rollback changed it, so undo can put it back.
 *
 * @param state block state string
 * @param data compressed block entity data, or null when the block had none
 */
public record Snapshot(Position pos, String state, byte[] data) {}
