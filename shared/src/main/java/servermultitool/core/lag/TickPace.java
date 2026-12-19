package servermultitool.core.lag;

/**
 * The speed the server was told to run at. Before Minecraft 1.20.3 that is always {@link #NORMAL}; later versions have
 * {@code /tick rate}, and {@code /tick freeze} and {@code /tick sprint}, which count as paused: the speed then says
 * nothing about lag.
 */
public record TickPace(double rate, boolean paused) {
    public static final double NORMAL_RATE = 20;
    public static final TickPace NORMAL = new TickPace(NORMAL_RATE, false);

    public TickPace {
        if (!(rate > 0)) {
            rate = NORMAL_RATE;
        }
    }
}
