package servermultitool.core.statuscard;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import servermultitool.core.text.Texts;

class CardSaverTest {
    @TempDir
    Path dir;
    final List<String> warnings = new CopyOnWriteArrayList<>();

    @Test
    void closeWritesTheNewest() throws Exception {
        Path f = dir.resolve("status-card").resolve("state.json");
        AtomicReference<String> state = new AtomicReference<>("1");
        CardSaver s = new CardSaver(f, state::get, Texts.loadDefault(), warnings::add);
        s.saveSoon();
        state.set("2");
        s.close();
        s.saveSoon();
        assertEquals("2", Files.readString(f));
        assertTrue(warnings.isEmpty(), warnings.toString());
    }

    @Test
    void failureIsLoggedOnce() throws Exception {
        Path notAFolder = dir.resolve("file");
        Files.writeString(notAFolder, "x");
        CardSaver s = new CardSaver(notAFolder.resolve("state.json"), () -> "1", Texts.loadDefault(), warnings::add);
        s.saveSoon();
        s.saveSoon();
        s.close();
        assertEquals(1, warnings.size(), warnings.toString());
    }
}
