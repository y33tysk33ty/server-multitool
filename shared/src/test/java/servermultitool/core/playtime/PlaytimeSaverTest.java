package servermultitool.core.playtime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class PlaytimeSaverTest {
    @TempDir Path dir;
    final List<String> warnings = new CopyOnWriteArrayList<>();
    final UUID a = UUID.randomUUID();

    PlaytimeStore store(Path file) {
        PlaytimeStore s = PlaytimeStore.load(file, warnings::add);
        s.getOrCreate(a, "Alice").setSeconds(5);
        return s;
    }

    long secondsIn(Path file) {
        return PlaytimeStore.load(file, warnings::add).get(a).orElseThrow().activeSeconds();
    }

    @Test
    void closeWritesWhatChangedLast() {
        Path file = dir.resolve("playtime").resolve("players.json");
        PlaytimeStore s = store(file);
        PlaytimeSaver saver = new PlaytimeSaver(file, s, warnings::add);
        saver.saveSoon();
        s.get(a).orElseThrow().setSeconds(9);
        saver.close();
        assertEquals(9, secondsIn(file));
        assertFalse(s.isDirty());
        assertTrue(warnings.isEmpty(), warnings.toString());
    }

    @Test
    void saveSoonWritesOnItsOwnThread() throws Exception {
        Path file = dir.resolve("players.json");
        PlaytimeStore s = store(file);
        try (PlaytimeSaver saver = new PlaytimeSaver(file, s, warnings::add)) {
            saver.saveSoon();
            long end = System.nanoTime() + 5_000_000_000L;
            while (!Files.exists(file) && System.nanoTime() < end) Thread.sleep(5);
            assertEquals(5, secondsIn(file));
        }
    }

    @Test
    void nothingChangedWritesNothing() {
        Path file = dir.resolve("players.json");
        PlaytimeStore s = PlaytimeStore.load(file, warnings::add);
        PlaytimeSaver saver = new PlaytimeSaver(file, s, warnings::add);
        saver.saveSoon();
        saver.close();
        assertFalse(Files.exists(file));
    }

    @Test
    void failedWriteKeepsTheStoreDirty() throws Exception {
        Path blocked = Files.writeString(dir.resolve("blocked"), "a file, not a folder");
        Path file = blocked.resolve("players.json");
        PlaytimeStore s = store(file);
        PlaytimeSaver saver = new PlaytimeSaver(file, s, warnings::add);
        saver.saveSoon();
        saver.close();
        assertTrue(s.isDirty());
        assertEquals(1, warnings.size(), warnings.toString());
    }
}
