package servermultitool.core.lag.fix;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import servermultitool.testutil.TestClock;

class FixTokensTest {
    private final TestClock clock = new TestClock();
    private final FixTokens tokens = new FixTokens(clock, Duration.ofMinutes(10));

    private static FixTarget target(int x) {
        return new FixTarget(FixKind.TELEPORT, "minecraft:overworld", x, 64, 0, "minecraft:hopper", "r1");
    }

    @Test
    void consumeOnce() {
        String t = tokens.issue(target(1));
        assertEquals(12, t.length());
        assertTrue(t.matches("[A-Za-z0-9_-]{12}"));
        assertEquals(Optional.of(target(1)), tokens.consume(t));
        assertEquals(Optional.empty(), tokens.consume(t));
        assertEquals(Optional.empty(), tokens.peek(t));
    }

    @Test
    void expiresAfterTtl() {
        String t = tokens.issue(target(1));
        clock.advance(Duration.ofMinutes(9));
        assertTrue(tokens.peek(t).isPresent());
        clock.advance(Duration.ofMinutes(2));
        assertEquals(Optional.empty(), tokens.peek(t));
        assertEquals(Optional.empty(), tokens.consume(t));
    }

    @Test
    void changingTheLifetimeKeepsTokensAlreadyIssued() {
        String old = tokens.issue(target(1));
        tokens.setTtl(Duration.ofMinutes(1));
        String fresh = tokens.issue(target(2));
        clock.advance(Duration.ofMinutes(2));
        assertTrue(tokens.peek(old).isPresent()); // still has its own 10 minutes
        assertEquals(Optional.empty(), tokens.peek(fresh)); // the new 1 minute applies to new tokens
    }

    @Test
    void purgeExpiredRemovesOld() {
        String old = tokens.issue(target(1));
        clock.advance(Duration.ofMinutes(11));
        String fresh = tokens.issue(target(2));
        tokens.purgeExpired();
        assertEquals(Optional.empty(), tokens.peek(old));
        assertTrue(tokens.peek(fresh).isPresent());
    }

    @Test
    void unknownTokenEmpty() {
        assertEquals(Optional.empty(), tokens.peek("nope"));
        assertEquals(Optional.empty(), tokens.consume("nope"));
        assertEquals(Optional.empty(), tokens.consume(null));
    }

    @Test
    void peekDoesNotConsume() {
        String t = tokens.issue(target(1));
        assertTrue(tokens.peek(t).isPresent());
        assertTrue(tokens.peek(t).isPresent());
        assertTrue(tokens.consume(t).isPresent());
    }

    @Test
    void boundedOldestDropped() {
        String first = tokens.issue(target(0));
        String second = tokens.issue(target(1));
        for (int i = 2; i < 1000; i++) {
            tokens.issue(target(i));
        }
        assertTrue(tokens.peek(first).isPresent());
        tokens.issue(target(1000));
        assertEquals(Optional.empty(), tokens.peek(first));
        assertTrue(tokens.peek(second).isPresent());
    }
}
