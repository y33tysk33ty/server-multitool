package servermultitool.core.lag;

import servermultitool.core.alert.Severity;

/** Decides how loudly a lag report is raised. */
public final class SeverityRule {
    private SeverityRule() {
    }

    /**
     * Warning and critical need the server to actually be slow: the trend or sustained trigger fired, or the
     * investigation's average tick time was at least half the sustained threshold. A staff check on a server below
     * that is {@link Severity#INFO}, whatever the shares (on an almost empty tick any one thing is a big share).
     *
     * @param avgMspt the investigation's average tick time in ms
     */
    public static Severity of(LagTrigger.Reason r, double currentTps, double avgMspt, Findings f, LagSettings s) {
        return of(r, currentTps, avgMspt, f, s, TickPace.NORMAL_RATE);
    }

    /** @param rate the TPS the server is told to run at; the limits are fitted to it */
    public static Severity of(LagTrigger.Reason r, double currentTps, double avgMspt, Findings f, LagSettings s,
                              double rate) {
        LagLimits limits = LagLimits.of(s, rate);
        boolean slow = r != LagTrigger.Reason.MANUAL || avgMspt >= limits.sustainedMspt() / 2.0;
        if (!slow) {
            return Severity.INFO;
        }
        if (r == LagTrigger.Reason.SUSTAINED && currentTps < limits.criticalTps()) {
            return Severity.CRITICAL;
        }
        if (!f.suspects().isEmpty() && f.suspects().get(0).sharePercent() >= s.criticalSharePercent()) {
            return Severity.CRITICAL;
        }
        return Severity.WARNING;
    }
}
