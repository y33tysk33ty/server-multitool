package servermultitool.core.blocklog;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import servermultitool.core.blocklog.PendingActions.Status;

class PendingActionsTest {
    private static final long FIVE_MINUTES = 5 * 60_000L;

    @Test
    void previewExpiresAfterFiveMinutes() {
        PendingActions<String> p = new PendingActions<>();
        p.put("steve", "rollback", "a", 1_000);
        p.put("alex", "rollback", "b", 1_000);
        PendingActions.Taken<String> inTime = p.take("steve", "rollback", 1_000 + FIVE_MINUTES);
        assertEquals(Status.FOUND, inTime.status());
        assertEquals("a", inTime.action());
        PendingActions.Taken<String> late = p.take("alex", "rollback", 1_000 + FIVE_MINUTES + 1);
        assertEquals(Status.EXPIRED, late.status());
        assertEquals(null, late.action());
        // taken or expired, it is gone
        assertEquals(Status.NONE, p.take("steve", "rollback", 2_000).status());
        assertEquals(Status.NONE, p.take("alex", "rollback", 2_000).status());
    }

    @Test
    void newPreviewReplacesOld() {
        PendingActions<String> p = new PendingActions<>();
        p.put("steve", "rollback", "first", 0);
        p.put("steve", "undo", "second", 10);
        // one preview per staff member: the undo preview replaced the rollback one
        assertEquals(Status.NONE, p.take("steve", "rollback", 20).status());
        PendingActions.Taken<String> t = p.take("steve", "undo", 20);
        assertEquals(Status.FOUND, t.status());
        assertEquals("second", t.action());
    }

    @Test
    void confirmingTheOtherKindLeavesThePreviewWaiting() {
        PendingActions<String> p = new PendingActions<>();
        p.put("#console", "rollback", "r", 0);
        assertEquals(Status.NONE, p.take("#console", "undo", 1).status());
        assertEquals(Status.FOUND, p.take("#console", "rollback", 2).status());
    }

    @Test
    void cancelRemovesOnlyAWaitingPreviewOfThatKind() {
        PendingActions<String> p = new PendingActions<>();
        p.put("steve", "rollback", "r", 0);
        assertFalse(p.cancel("steve", "undo", 1));
        assertTrue(p.cancel("steve", "rollback", 1));
        assertFalse(p.cancel("steve", "rollback", 2));
        p.put("alex", "undo", "u", 0);
        assertFalse(p.cancel("alex", "undo", FIVE_MINUTES + 1)); // already expired
    }

    @Test
    void clearForgetsEveryone() {
        PendingActions<String> p = new PendingActions<>();
        p.put("steve", "rollback", "r", 0);
        p.clear();
        assertEquals(Status.NONE, p.take("steve", "rollback", 1).status());
    }

    @Test
    void takeAndCancelDropOtherSendersRunOutPreviews() {
        PendingActions<String> p = new PendingActions<>();
        p.put("alex", "undo", "u", 0);
        p.put("steve", "rollback", "r", FIVE_MINUTES);
        p.take("steve", "rollback", FIVE_MINUTES + 1);
        assertEquals(0, p.size()); // alex's ran out and was dropped
        p.put("alex", "undo", "u", 0);
        p.put("sam", "undo", "s", FIVE_MINUTES);
        p.cancel("sam", "undo", FIVE_MINUTES + 1);
        assertEquals(0, p.size());
    }

    @Test
    void forgetDropsAWaitingPreviewOfAnyKind() {
        PendingActions<String> p = new PendingActions<>();
        p.put("steve", "undo", "u", 0);
        p.forget("steve");
        assertEquals(Status.NONE, p.take("steve", "undo", 1).status());
    }
}
