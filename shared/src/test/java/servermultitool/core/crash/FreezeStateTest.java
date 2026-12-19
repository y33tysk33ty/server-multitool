package servermultitool.core.crash;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class FreezeStateTest {
    private static final FreezeFindings FOUND = new FreezeFindings(
            new ModGuess("examplemachines", CrashConfidence.LIKELY, List.of(), List.of()), "Grinder.tick",
            Optional.empty(), Optional.empty(), 15_000);

    @Test
    void historyCanBeClaimedOnlyOnce() {
        FreezeState s = new FreezeState();
        assertFalse(s.claimHistory(), "no freeze, nothing to claim");
        s.set(FOUND, false);
        assertTrue(s.claimHistory());
        assertFalse(s.claimHistory());
        assertTrue(s.latest().orElseThrow().historyRecorded());
        s.set(FOUND, true);
        assertFalse(s.claimHistory());
    }

    @Test
    void racingClaimsLetExactlyOneWin() throws InterruptedException {
        for (int round = 0; round < 200; round++) {
            FreezeState s = new FreezeState();
            s.set(FOUND, false);
            CountDownLatch go = new CountDownLatch(1);
            AtomicInteger wins = new AtomicInteger();
            List<Thread> threads = new ArrayList<>();
            for (int i = 0; i < 4; i++) {
                Thread t = new Thread(() -> {
                    try {
                        go.await();
                    } catch (InterruptedException e) {
                        return;
                    }
                    if (s.claimHistory()) {
                        wins.incrementAndGet();
                    }
                });
                threads.add(t);
                t.start();
            }
            go.countDown();
            for (Thread t : threads) {
                t.join();
            }
            assertEquals(1, wins.get(), "round " + round);
        }
    }
}
