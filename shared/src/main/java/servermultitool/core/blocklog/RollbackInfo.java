package servermultitool.core.blocklog;

/** One saved rollback: who ran it, with which filters, and where it stands (for example running, done, undone). */
public record RollbackInfo(long id, long timeMillis, String staff, String filters, String state) {}
