package servermultitool.core.lag.fix;

/** What a fix token stands for. {@code what} is the entity or block entity type id. */
public record FixTarget(FixKind kind, String dimension, int x, int y, int z, String what, String reportName) {}
