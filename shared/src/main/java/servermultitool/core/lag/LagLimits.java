package servermultitool.core.lag;

/**
 * The speed limits of {@link LagSettings}, fitted to the rate the server was told to run at. The settings are written
 * for 20 TPS: at half that rate a tick may take twice as long, and a drop of half as many TPS is as bad.
 */
public record LagLimits(double sustainedMspt, double trendDropTps, double trendRiseMspt, double trendMinMspt,
                        double criticalTps) {

    public static LagLimits of(LagSettings s, double rate) {
        double time = TickPace.NORMAL_RATE / rate;
        double speed = rate / TickPace.NORMAL_RATE;
        return new LagLimits(s.sustainedMsptThreshold() * time, s.trendDropTps() * speed, s.trendRiseMspt() * time,
                s.trendMinMspt() * time, s.criticalTps() * speed);
    }
}
