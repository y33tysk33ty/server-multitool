package servermultitool.core.blocklog;

/** A block position in a world; where the staff member running a search stands. */
public record Position(String world, int x, int y, int z) {}
