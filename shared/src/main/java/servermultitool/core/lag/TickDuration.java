package servermultitool.core.lag;

/**
 * Chooses the tick time Lag Detective works with (spec §9.1). The game's own number ({@code tickTimes}) is taken
 * before the end-of-tick server event, so it leaves out every mod's work there. Lag Detective therefore times the
 * whole {@code MinecraftServer#tickServer} itself and uses the game's number only when that timer is missing.
 */
public final class TickDuration {
    private TickDuration() {
    }

    /**
     * @param fullTickHooked    true once the whole-tick timer hook has run (it is installed)
     * @param lastFullTickNanos the last finished tick's whole {@code tickServer} time; 0 before the first one
     * @param gameTickNanos     the game's own tick time for the same tick
     */
    public static long pick(boolean fullTickHooked, long lastFullTickNanos, long gameTickNanos) {
        return fullTickHooked && lastFullTickNanos > 0 ? lastFullTickNanos : gameTickNanos;
    }
}
