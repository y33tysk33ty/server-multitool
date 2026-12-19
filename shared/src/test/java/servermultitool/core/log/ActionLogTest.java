package servermultitool.core.log;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import servermultitool.core.alert.Location;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;

class ActionLogTest {
    private final Clock clock = Clock.fixed(Instant.parse("2026-12-05T16:00:00Z"), ZoneOffset.UTC);

    @TempDir
    Path temp;

    @Test
    void appendsLines() throws Exception {
        Path file = temp.resolve("logs/actions.log");
        ActionLog log = new ActionLog(file, clock, w -> {
        });
        log.record("Steve", "teleport", Optional.of(new Location("minecraft:the_nether", 1, 2, 3)), "to hub");
        log.record("Alex", "kick", Optional.empty(), "afk");
        assertEquals(List.of(
                "2026-12-05T16:00:00Z Steve teleport at Nether 1/2/3 \u2014 to hub",
                "2026-12-05T16:00:00Z Alex kick \u2014 afk"), Files.readAllLines(file));
    }

    @Test
    void unwritableFolderWarnsOnceAndDoesNotThrow() throws Exception {
        Path blocker = Files.writeString(temp.resolve("blocker"), "x");
        List<String> warnings = new ArrayList<>();
        ActionLog log = new ActionLog(blocker.resolve("actions.log"), clock, warnings::add);
        assertDoesNotThrow(() -> log.record("a", "b", Optional.empty(), "c"));
        assertDoesNotThrow(() -> log.record("a", "b", Optional.empty(), "c"));
        assertEquals(1, warnings.size());
    }

    @Test
    void nullInputsDoNotThrow() {
        ActionLog log = new ActionLog(temp.resolve("a.log"), clock, w -> {
        });
        assertDoesNotThrow(() -> log.record(null, null, Optional.empty(), null));
    }
}
