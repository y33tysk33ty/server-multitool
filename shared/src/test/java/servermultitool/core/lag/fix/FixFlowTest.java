package servermultitool.core.lag.fix;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import servermultitool.testutil.TestClock;

class FixFlowTest {
    private final TestClock clock = new TestClock();
    private final FixTokens tokens = new FixTokens(clock, Duration.ofMinutes(10));
    private final List<FixTarget> ran = new ArrayList<>();
    private FixOutcome next = new FixOutcome(true, 7, "lag.fix.done");
    private final FixFlow flow = new FixFlow(tokens, t -> {
        ran.add(t);
        return next;
    });

    private String issue(FixKind kind) {
        return tokens.issue(new FixTarget(kind, "minecraft:overworld", 1, 64, 2, "minecraft:cow", "r1"));
    }

    @Test
    void confirmRequiredForCull() {
        String token = issue(FixKind.CULL_MOBS);
        FixFlow.Result first = flow.apply(token, false);
        assertEquals(FixFlow.Status.NEEDS_CONFIRM, first.status());
        assertTrue(ran.isEmpty());
        assertTrue(tokens.peek(token).isPresent(), "token survives until confirmed");
        FixFlow.Result second = flow.apply(token, true);
        assertEquals(FixFlow.Status.EXECUTED, second.status());
        assertEquals(next, second.outcome());
        assertEquals(1, ran.size());
    }

    @Test
    void confirmRequiredForClear() {
        // clearing deletes items for good (a player's dropped stuff too), so it asks first like the cull
        String token = issue(FixKind.CLEAR_ITEMS);
        assertEquals(FixFlow.Status.NEEDS_CONFIRM, flow.apply(token, false).status());
        assertTrue(ran.isEmpty());
        assertTrue(tokens.peek(token).isPresent(), "token survives until confirmed");
        assertEquals(FixFlow.Status.EXECUTED, flow.apply(token, true).status());
        assertEquals(1, ran.size());
    }

    @Test
    void noConfirmNeededForTeleportOrSingleMachine() {
        assertEquals(FixFlow.Status.EXECUTED, flow.apply(issue(FixKind.TELEPORT), false).status());
        assertEquals(FixFlow.Status.EXECUTED, flow.apply(issue(FixKind.FREEZE_BLOCK_ENTITY), false).status());
        assertEquals(2, ran.size());
    }

    @Test
    void secondClickAfterUseIsExpired() {
        String token = issue(FixKind.TELEPORT);
        flow.apply(token, false);
        assertEquals(FixFlow.Status.EXPIRED, flow.apply(token, false).status());
        assertEquals(1, ran.size());
    }

    @Test
    void expiredTokenRefused() {
        String token = issue(FixKind.CULL_MOBS);
        clock.advance(Duration.ofMinutes(11));
        assertEquals(FixFlow.Status.EXPIRED, flow.apply(token, true).status());
        assertEquals(FixFlow.Status.EXPIRED, flow.apply("nonsense", false).status());
        assertTrue(ran.isEmpty());
    }

    @Test
    void nothingLeftUsesToken() {
        next = new FixOutcome(false, 0, "lag.fix.nothingLeft");
        String token = issue(FixKind.CLEAR_ITEMS);
        FixFlow.Result r = flow.apply(token, true);
        assertEquals(FixFlow.Status.EXECUTED, r.status());
        assertFalse(r.outcome().done());
        assertEquals("lag.fix.nothingLeft", r.outcome().messageKey());
        assertEquals(FixFlow.Status.EXPIRED, flow.apply(token, true).status());
    }
}
