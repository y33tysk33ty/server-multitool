package servermultitool.core.lag;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Set;
import org.junit.jupiter.api.Test;

class LoadedChunksTest {
    @Test
    void knowsWhichChunksWereLoaded() {
        LoadedChunks l = new LoadedChunks(Set.of(new ChunkRef("a", -5, 7), new ChunkRef("a", 7, -5),
                new ChunkRef("a", 0, 0), new ChunkRef("b", 1, 1)));
        assertTrue(l.contains("a", -5, 7));
        assertTrue(l.contains("a", 7, -5));
        assertTrue(l.contains("a", 0, 0));
        assertTrue(l.contains("b", 1, 1));
        assertFalse(l.contains("a", 1, 1));
        assertFalse(l.contains("a", -5, -5));
        assertFalse(l.contains("c", 0, 0));
    }
}
