package servermultitool.core.config;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import org.junit.jupiter.api.Test;
import servermultitool.core.text.Texts;

class ReloadReplyTest {
    private static final Texts T = Texts.loadDefault();

    @Test
    void allFilesReadSaysReloaded() {
        assertEquals(List.of("Settings reloaded.", "Turning modules on or off takes effect after a restart."),
                ReloadReply.lines(T, List.of()));
    }

    @Test
    void unreadableFilesAreNamedOneLineEach() {
        assertEquals(List.of(
                "Could not read config.json; kept its previous settings. Everything else was reloaded.",
                "Could not read lag-detective.json; kept its previous settings. Everything else was reloaded.",
                "Turning modules on or off takes effect after a restart."),
                ReloadReply.lines(T, List.of("config.json", "lag-detective.json")));
    }
}
