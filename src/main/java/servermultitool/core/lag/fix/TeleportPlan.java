package servermultitool.core.lag.fix;

import java.util.OptionalInt;

/** Decides where a teleport fix puts the player. The Minecraft side only measures; this decides. */
public final class TeleportPlan {
    private TeleportPlan() {
    }

    /**
     * The y to stand at, or empty when there is no safe place.
     *
     * @param targetSafe  the reported spot itself has room, solid ground below and no fire or lava
     * @param surfaceY    the first free block above the highest blocking block in the column
     * @param surfaceSafe the spot at {@code surfaceY} is safe and the dimension has no ceiling over it
     * @param minBuildY   the world's lowest block; a surface at or below it means a void column
     */
    public static OptionalInt pickY(int targetY, boolean targetSafe, int surfaceY, boolean surfaceSafe,
                                    int minBuildY) {
        if (targetSafe) {
            return OptionalInt.of(targetY);
        }
        if (surfaceY > minBuildY && surfaceSafe) {
            return OptionalInt.of(surfaceY);
        }
        return OptionalInt.empty();
    }
}
