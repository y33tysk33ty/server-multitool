package servermultitool.core.blocklog;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class LastResultsTest {
    private static final long TTL = 600_000L;
    private static final ResultPages A = new ResultPages(List.of(), false);
    private static final ResultPages B = new ResultPages(List.of(), true);

    @Test
    void keepsTheLastResultPerSender() {
        LastResults r = new LastResults(TTL);
        r.put("steve", A, 0);
        r.put("console", B, 0);
        assertEquals(Optional.of(A), r.get("steve", 1));
        assertEquals(Optional.of(B), r.get("console", 1));
        assertTrue(r.get("alex", 1).isEmpty());
    }

    @Test
    void aNewResultReplacesTheOldOne() {
        LastResults r = new LastResults(TTL);
        r.put("steve", A, 0);
        r.put("steve", B, 5);
        assertEquals(Optional.of(B), r.get("steve", 6));
    }

    @Test
    void resultsExpireAfterTheTimeToLive() {
        LastResults r = new LastResults(TTL);
        r.put("steve", A, 1000);
        assertEquals(Optional.of(A), r.get("steve", 1000 + TTL));
        assertTrue(r.get("steve", 1000 + TTL + 1).isEmpty());
    }

    @Test
    void expiredResultsAreDroppedWhenAnotherIsStored() {
        LastResults r = new LastResults(TTL);
        r.put("steve", A, 0);
        r.put("alex", B, TTL + 1);
        assertEquals(1, r.size());
    }

    @Test
    void removeForgetsOneSender() {
        LastResults r = new LastResults(TTL);
        r.put("steve", A, 0);
        r.put("alex", B, 0);
        r.remove("steve");
        assertTrue(r.get("steve", 1).isEmpty());
        assertEquals(Optional.of(B), r.get("alex", 1));
    }

    @Test
    void clearForgetsEverything() {
        LastResults r = new LastResults(TTL);
        r.put("steve", A, 0);
        r.clear();
        assertTrue(r.get("steve", 0).isEmpty());
    }
}
