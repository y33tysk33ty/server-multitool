package servermultitool.core.blocklog;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import servermultitool.core.alert.Alert;
import servermultitool.core.alert.AlertEvent;
import servermultitool.core.alert.Location;
import servermultitool.core.alert.Severity;
import servermultitool.core.text.Texts;

/** The staff alert (Discord event {@code rollback}) sent when a rollback or an undo of one ends. */
public final class RollbackAlerts {
    private static final String MODULE_ID = "block_log";

    private RollbackAlerts() {
    }

    /**
     * @param undo an undo rather than a rollback
     * @param staff who ran it
     * @param count changes made (undo: spots put back)
     * @param filters the rollback's filters as typed
     * @param finished false when it stopped before the end
     * @param rollbackId the rollback (or the one undone); keeps alerts apart
     */
    public static Alert alert(Texts t, boolean undo, String staff, int count, String filters, boolean finished,
            long rollbackId, Optional<Location> where) {
        String kind = undo ? "undo" : "rollback";
        Map<String, String> values = new HashMap<>();
        values.put("staff", staff);
        SearchParser.playerFilter(filters).ifPresent(player -> values.put("player", player));
        values.put("count", String.valueOf(count));
        String title = t.get("blocklog.alert." + kind + ".title", staff);
        String body = t.get("blocklog.alert." + kind + ".body", staff, count, filters)
                + (finished ? "" : " " + t.get("blocklog.alert.stoppedEarly"));
        return new Alert(MODULE_ID, Severity.WARNING, title, body, where, List.of(), Optional.empty(),
                kind + ":" + rollbackId, Optional.of(AlertEvent.ROLLBACK), values);
    }
}
