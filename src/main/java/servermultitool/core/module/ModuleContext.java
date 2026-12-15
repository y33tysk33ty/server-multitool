package servermultitool.core.module;

import java.util.function.Consumer;
import java.util.function.Supplier;
import servermultitool.core.activity.ActivityHistory;
import servermultitool.core.activity.AreaPresence;
import servermultitool.core.alert.AlertService;
import servermultitool.core.config.SmtSettings;
import servermultitool.core.log.ActionLog;
import servermultitool.core.report.ReportStore;
import servermultitool.core.text.Texts;

/** Services handed to each module when it starts. */
public record ModuleContext(AlertService alerts, ReportStore reports, ActionLog actions, ActivityHistory activity,
                            AreaPresence presence, Texts texts, Supplier<SmtSettings> settings,
                            Consumer<String> log) {
    /** Shows only the current settings, through {@link SmtSettings#toString()}, which hides the webhook URL. */
    @Override
    public String toString() {
        return "ModuleContext[settings=" + settings.get() + "]";
    }
}
