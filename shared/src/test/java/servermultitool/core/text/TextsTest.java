package servermultitool.core.text;

import static org.junit.jupiter.api.Assertions.*;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.Test;

class TextsTest {
    private static Texts of(String json) {
        return Texts.load(new ByteArrayInputStream(json.getBytes(StandardCharsets.UTF_8)));
    }

    @Test
    void replacesNumberedPlaceholders() {
        assertEquals("Hi Sam, 3!", of("{\"a\":\"Hi {0}, {1}!\"}").get("a", "Sam", 3));
    }

    @Test
    void aValueThatLooksLikeAPlaceholderIsNotFilledAgain() {
        assertEquals("Search {1}: 7 results", of("{\"a\":\"Search {0}: {1} results\"}").get("a", "{1}", 7));
    }

    @Test
    void aPlaceholderWithoutAValueStaysAndRepeatsAreAllFilled() {
        assertEquals("x {2} x", of("{\"a\":\"{0} {2} {0}\"}").get("a", "x"));
    }

    @Test
    void missingKeyReturnsKey() {
        assertEquals("nope", of("{}").get("nope"));
    }

    @Test
    void defaultFileHasCoreKeys() {
        Texts t = Texts.loadDefault();
        List<String> keys = List.of("chat.prefix", "alert.location", "alert.fix", "alert.report",
                "cmd.modules.header", "cmd.modules.line", "cmd.modules.none", "cmd.reload.done",
                "cmd.reload.restartNote", "cmd.reports.header", "cmd.reports.none",
                "cmd.alerttest.title", "cmd.alerttest.body", "cmd.alerttest.sent", "cmd.alerttest.fix", "cmd.reload.failed", "cmd.noPermission");
        for (String k : keys) {
            assertNotEquals(k, t.get(k), "missing key " + k);
        }
    }
}
