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
        boolean slow = r != LagTrigger.Reason.MANUAL || avgMspt >= s.sustainedMsptThreshold() / 2.0;
        if (!slow) {
            return Severity.INFO;
        }
        if (r == LagTrigger.Reason.SUSTAINED && currentTps < s.criticalTps()) {
            return Severity.CRITICAL;
        }
        if (!f.suspects().isEmpty() && f.suspects().get(0).sharePercent() >= s.criticalSharePercent()) {
            return Severity.CRITICAL;
        }
        return Severity.WARNING;
    }
}
