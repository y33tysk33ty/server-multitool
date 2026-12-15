package servermultitool.core.alert;

import java.util.List;
import java.util.Optional;
import servermultitool.core.text.Texts;

/** Made-up alerts for {@code /smt alert test <event>}. Kept free of Minecraft types so it can be unit-tested. */
public final class AlertSamples {
    private AlertSamples() {
    }

    /**
     * A made-up alert for one event: its module, its built-in severity and its sample values. The severities match
     * the real alerts (CrashReportText); AlertTestCommandLogicTest compares them.
     */
    public static Alert sampleAlert(AlertEvent e, Texts t) {
        Severity severity = switch (e) {
            case CRASH, WATCHDOG, FROZEN, STILL_FROZEN, STARTUP_CRASH, STARTUP_FREEZE_KILLED,
                 STARTUP_WATCHDOG -> Severity.CRITICAL;
            case RECOVERED, STARTUP_CRASH_DETAILS, STARTUP_HARD_KILL_SIGNS, LAG_TREND, LAG_SUSTAINED,
                 LAG_MANUAL -> Severity.WARNING;
            default -> Severity.INFO;
        };
        return new Alert(e.moduleId(), severity, t.get("cmd.alerttest.eventTitle", e.id()),
                t.get("cmd.alerttest.eventBody", e.id()), Optional.empty(), List.of(), Optional.empty(),
                "test:" + e.id(), Optional.of(e), e.sampleValues());
    }
}
