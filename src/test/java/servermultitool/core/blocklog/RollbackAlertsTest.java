package servermultitool.core.blocklog;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import servermultitool.core.alert.Alert;
import servermultitool.core.alert.AlertEvent;
import servermultitool.core.alert.Location;
import servermultitool.core.alert.Severity;
import servermultitool.core.text.Texts;

class RollbackAlertsTest {
    private static final Texts T = Texts.loadDefault();

    @Test
    void rollbackAlertNamesStaffPlayerAndCount() {
        Location at = new Location("minecraft:overworld", 1, 2, 3);
        Alert a = RollbackAlerts.alert(T, false, "Admin", 1240, "player:Griefer time:2h", true, 7, Optional.of(at));
        assertEquals("block_log", a.moduleId());
        assertEquals(Severity.WARNING, a.severity());
        assertEquals(Optional.of(AlertEvent.ROLLBACK), a.event());
        assertEquals("Rollback by Admin", a.title());
        assertEquals("Admin rolled back 1240 changes. Filters: player:Griefer time:2h", a.body());
        assertEquals(Map.of("staff", "Admin", "player", "Griefer", "count", "1240"), a.values());
        assertEquals(Optional.of(at), a.location());
    }

    @Test
    void undoAlertOfAnAreaRollbackStoppedEarly() {
        Alert a = RollbackAlerts.alert(T, true, "console", 37, "radius:10 time:1h", false, 8, Optional.empty());
        assertEquals("Rollback undone by console", a.title());
        assertEquals("console undid a rollback; 37 spots were put back. Its filters: radius:10 time:1h"
                + " It stopped before the end.", a.body());
        assertEquals(Map.of("staff", "console", "count", "37"), a.values()); // no player: filter, no {player}
    }
}
