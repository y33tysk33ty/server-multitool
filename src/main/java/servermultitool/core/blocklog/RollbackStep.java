package servermultitool.core.blocklog;

/** One change a rollback makes. */
public sealed interface RollbackStep {
    Position pos();

    /** The log row this step came from. */
    long recordId();

    /** Put a block state at the position; {@code payloadLogId} is the record holding its saved contents, or 0. */
    record SetBlock(Position pos, String state, long payloadLogId, long recordId) implements RollbackStep {}

    /** Put items back into the container at the position. */
    record AddItems(Position pos, String itemId, int count, long payloadLogId, long recordId) implements RollbackStep {}

    /** Take items back out; {@code payloadLogId} 0 means plain stacks only. */
    record RemoveItems(Position pos, String itemId, int count, long payloadLogId, long recordId) implements RollbackStep {}
}
