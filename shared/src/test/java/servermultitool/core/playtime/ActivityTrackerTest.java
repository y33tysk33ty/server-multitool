package servermultitool.core.playtime;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.file.Path;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ActivityTrackerTest {
    @TempDir Path dir;
    static final AfkState BY_TIMER = new AfkState(true, true, 0);
    ActivityTracker tracker;
    PlayerRecord r;

    @BeforeEach
    void setUp() {
        tracker = new ActivityTracker();
        r = PlaytimeStore.load(dir.resolve("p.json"), w -> {}).getOrCreate(UUID.randomUUID(), "P");
    }

    /** {@code n} seconds not AFK, with this many activities seen so far. */
    void play(int n, long activities) {
        for (int i = 0; i < n; i++) tracker.tick(r, new AfkState(false, false, activities), false, 1000);
    }

    @Test
    void countsOnlyWhenNotAfk() {
        play(10, 0);
        for (int i = 0; i < 5; i++) tracker.tick(r, new AfkState(true, false, 1), false, 1000);
        assertEquals(10, r.activeSeconds());
    }

    @Test
    void idleSecondsAreHeldBackUntilActivity() {
        play(400, 0);
        assertEquals(400, r.activeSeconds());
        assertEquals(0, r.safeSeconds());
        play(1, 1);
        assertEquals(401, r.safeSeconds());
    }

    @Test
    void goingAfkByTimerDoesNotReleaseHeldBackSeconds() {
        play(300, 0);
        for (int i = 0; i < 60; i++) tracker.tick(r, BY_TIMER, false, 1000);
        assertEquals(300, r.activeSeconds());
        assertEquals(0, r.safeSeconds());
        play(1, 1);
        assertEquals(301, r.safeSeconds());
    }

    @Test
    void removeIdleTakesHeldBackSecondsOffOnce() {
        play(100, 1);
        play(300, 1);
        for (int i = 0; i < 10; i++) tracker.tick(r, new AfkState(true, true, 1), true, 1000);
        // the second with the activity is confirmed; the 399 after it were idle
        assertEquals(1, r.activeSeconds());
        assertEquals(1, r.safeSeconds());
    }

    @Test
    void afkCommandRemovesNothingAndReleasesTheSecondsBeforeIt() {
        play(200, 0);
        tracker.tick(r, new AfkState(true, false, 1), true, 1000); // typing /afk is an activity
        assertEquals(200, r.activeSeconds());
        assertEquals(200, r.safeSeconds());
    }

    @Test
    void joiningIsNotActivity() {
        for (int session = 0; session < 5; session++) {
            play(60, 0);
            tracker.forget(r.uuid());
        }
        assertEquals(300, r.activeSeconds());
        assertEquals(0, r.safeSeconds());
    }

    @Test
    void leavingKeepsConfirmedAndHeldBackSecondsApart() {
        play(100, 0);
        play(141, 1);
        tracker.forget(r.uuid());
        play(10, 0);
        // 100 + the second with the activity; everything after it is still held back
        assertEquals(101, r.safeSeconds());
        assertEquals(251, r.activeSeconds());
    }

    @Test
    void heldBackTimeNeverGrowsPastTheLimit() {
        for (int i = 0; i < 500; i++) tracker.tick(r, new AfkState(false, false, 0), false, 300);
        assertEquals(300, r.activeSeconds());
        tracker.tick(r, new AfkState(false, false, 1), false, 300);
        assertEquals(301, r.safeSeconds());
    }

    @Test
    void heldBackTimeAboveTheLimitFromAnOlderFileIsTrimmed() {
        r.setSeconds(30_000);
        r.setUnconfirmedSeconds(28_800); // piled up by an older version
        tracker.tick(r, new AfkState(false, false, 0), false, 300);
        assertEquals(300, r.unconfirmedSeconds());
        assertEquals(1_500, r.activeSeconds());
        tracker.tick(r, new AfkState(false, false, 1), false, 300);
        assertEquals(1_501, r.safeSeconds());
    }
}
