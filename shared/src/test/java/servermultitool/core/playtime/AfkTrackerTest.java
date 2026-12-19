package servermultitool.core.playtime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import servermultitool.core.playtime.AfkTracker.Kind;

class AfkTrackerTest {
    private long now = 5_000_000;
    private final AfkTracker afk = new AfkTracker(() -> now);
    private final UUID id = UUID.randomUUID();

    @BeforeEach
    void joinFirst() {
        afk.join(id);
    }

    @Test
    void timerMarksAfkAndAnyActivityEndsIt() {
        now += 299_000;
        assertFalse(afk.tick(id, 300));
        now += 1_000;
        assertTrue(afk.tick(id, 300));
        assertFalse(afk.tick(id, 300), "only told once");
        assertTrue(afk.state(id).afk());
        assertTrue(afk.state(id).timerAfk());
        assertTrue(afk.activity(id, Kind.CHAT));
        assertFalse(afk.state(id).afk());
        assertFalse(afk.state(id).timerAfk());
    }

    @Test
    void activityStartsTheTimerAgain() {
        now += 200_000;
        assertFalse(afk.activity(id, Kind.CAMERA), "was not AFK");
        now += 299_000;
        assertFalse(afk.tick(id, 300));
        now += 1_000;
        assertTrue(afk.tick(id, 300));
    }

    @Test
    void cameraEndsTimerAfkAtOnce() {
        now += 300_000;
        afk.tick(id, 300);
        assertTrue(afk.activity(id, Kind.CAMERA));
    }

    @Test
    void cameraJustAfterAfkCommandIsIgnored() {
        assertTrue(afk.toggle(id));
        long before = afk.state(id).activityCount();
        now += 2_999;
        assertFalse(afk.activity(id, Kind.CAMERA));
        assertTrue(afk.state(id).afk());
        assertEquals(before, afk.state(id).activityCount());
        now += 1;
        assertTrue(afk.activity(id, Kind.CAMERA));
        assertFalse(afk.state(id).afk());
    }

    @Test
    void chatEndsAfkCommandAtOnce() {
        afk.toggle(id);
        now += 1;
        assertTrue(afk.activity(id, Kind.CHAT));
    }

    @Test
    void commandEndsAfkCommandAtOnce() {
        afk.toggle(id);
        assertTrue(afk.activity(id, Kind.COMMAND));
    }

    @Test
    void afkCommandTwiceComesBack() {
        assertTrue(afk.toggle(id));
        assertFalse(afk.state(id).timerAfk());
        assertFalse(afk.toggle(id));
        now += 299_000;
        assertFalse(afk.tick(id, 300), "coming back starts the timer again");
    }

    @Test
    void timerLeavesAfkByCommandAlone() {
        afk.toggle(id);
        now += 400_000;
        assertFalse(afk.tick(id, 300));
        assertFalse(afk.state(id).timerAfk());
    }

    @Test
    void joiningCountsNoActivityAndStartsTheTimer() {
        assertEquals(0, afk.state(id).activityCount());
        afk.activity(id, Kind.CHAT);
        assertEquals(1, afk.state(id).activityCount());
        afk.toggle(id);
        afk.leave(id);
        now += 1_000_000;
        afk.join(id);
        assertFalse(afk.state(id).afk());
        assertEquals(0, afk.state(id).activityCount());
        assertFalse(afk.tick(id, 300));
    }

    @Test
    void someoneNeverSeenJoiningIsTreatedAsJustJoined() {
        UUID other = UUID.randomUUID(); // the module was switched on while they were online
        assertFalse(afk.tick(other, 300));
        now += 300_000;
        assertTrue(afk.tick(other, 300));
    }

    @Test
    void anotherModsAfkCommandNeverBringsBackSomeoneTheTimerMarked() {
        assertTrue(afk.otherAfkCommand(id), "goes AFK");
        assertTrue(afk.state(id).afk());
        assertTrue(afk.otherAfkCommand(id), "comes back");
        assertFalse(afk.state(id).afk());
        now += 300_000;
        afk.tick(id, 300);
        assertFalse(afk.otherAfkCommand(id), "the other mod only now marks them, so nothing changes here");
        assertTrue(afk.state(id).afk());
        assertTrue(afk.otherAfkCommand(id), "and the next one brings them back");
        assertFalse(afk.state(id).afk());
    }

    @Test
    void otherInputJustAfterAfkCommandIsIgnoredLikeTheCamera() {
        afk.toggle(id);
        now += 2_999;
        assertFalse(afk.activity(id, Kind.INPUT));
        now += 1;
        assertTrue(afk.activity(id, Kind.INPUT));
    }

    @Test
    void followsWhatAnotherModsAfkCommandReallyDid() {
        assertTrue(afk.follow(id, true));
        assertTrue(afk.state(id).afk());
        assertFalse(afk.state(id).timerAfk());
        assertFalse(afk.follow(id, true), "already");
        assertTrue(afk.follow(id, false));
        assertFalse(afk.state(id).afk());
        long before = afk.state(id).activityCount();
        assertFalse(afk.follow(id, false), "the command was refused");
        assertEquals(before + 1, afk.state(id).activityCount(), "but typing it was activity");
    }

    @Test
    void aLinkedModsCommandBringsBackSomeoneTheTimerMarkedInBoth() {
        now += 300_000;
        afk.tick(id, 300);
        assertTrue(afk.follow(id, false));
        assertFalse(afk.state(id).afk());
    }

    @Test
    void someoneMarkedByAnotherModsTimerIsTimerAfkWithoutActivity() {
        assertTrue(afk.markedElsewhere(id));
        assertTrue(afk.state(id).timerAfk());
        assertEquals(0, afk.state(id).activityCount());
        assertFalse(afk.markedElsewhere(id));
        assertTrue(afk.activity(id, Kind.CAMERA));
    }
}
