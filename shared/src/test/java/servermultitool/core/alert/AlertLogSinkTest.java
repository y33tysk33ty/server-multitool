package servermultitool.core.alert;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;

class AlertLogSinkTest {
    private final Clock clock = Clock.fixed(Instant.parse("2026-12-05T16:00:00Z"), ZoneOffset.UTC);

    @TempDir
    Path temp;

    private Alert alert(String body, Optional<Location> loc, List<SuggestedFix> fixes, Optional<String> report) {
        return new Alert("lag_detective", Severity.WARNING, "Lag spike", body, loc, fixes, report, "k");
    }

    @Test
    void writesOneLineWithAllParts() throws Exception {
        Path file = temp.resolve("logs/alerts.log");
        AlertLogSink sink = new AlertLogSink(file, clock);
        sink.deliver(alert("Too many hoppers", Optional.of(new Location("minecraft:overworld", 1, 64, -3)),
                List.of(new SuggestedFix("Remove hoppers"), new SuggestedFix("Slow them")),
                Optional.of("r.txt")));
        assertEquals("2026-12-05T16:00:00Z [WARNING] [lag_detective] Lag spike \u2014 Too many hoppers"
                        + " | at Overworld 1/64/-3 | fix: Remove hoppers; Slow them | report: r.txt"
                        + System.lineSeparator(),
                Files.readString(file));
        assertEquals(Channel.LOG, sink.channel());
    }

    @Test
    void omitsAbsentParts() throws Exception {
        Path file = temp.resolve("a.log");
        new AlertLogSink(file, clock).deliver(alert("b", Optional.empty(), List.of(), Optional.empty()));
        assertEquals("2026-12-05T16:00:00Z [WARNING] [lag_detective] Lag spike \u2014 b"
                + System.lineSeparator(), Files.readString(file));
    }

    @Test
    void flattensNewlines() throws Exception {
        Path file = temp.resolve("a.log");
        AlertLogSink sink = new AlertLogSink(file, clock);
        sink.deliver(alert("one\ntwo\r\nthree", Optional.empty(), List.of(), Optional.empty()));
        sink.deliver(alert("x", Optional.empty(), List.of(), Optional.empty()));
        List<String> lines = Files.readAllLines(file);
        assertEquals(2, lines.size());
        assertEquals("2026-12-05T16:00:00Z [WARNING] [lag_detective] Lag spike \u2014 one / two / three", lines.get(0));
    }
}
