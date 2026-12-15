package servermultitool.core.lag.fix;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

class FreezeRegistryTest {
    private static final String OW = "minecraft:overworld";
    private static final String NETHER = "minecraft:the_nether";

    @Test
    void idsAreStableAndUnfreezeWorks() {
        FreezeRegistry r = new FreezeRegistry();
        assertFalse(r.anyFrozen());
        String c = r.freezeChunk(OW, 3, -4);
        String b = r.freezeBlockEntity(OW, 10, 64, -20, "mod:pipe");
        assertEquals("c1", c);
        assertEquals("b1", b);
        assertEquals("c1", r.freezeChunk(OW, 3, -4));
        assertEquals("b1", r.freezeBlockEntity(OW, 10, 64, -20, "mod:pipe"));
        assertEquals("c2", r.freezeChunk(NETHER, 3, -4));
        assertTrue(r.anyFrozen());
        assertTrue(r.isBlockEntityFrozen(OW, FreezeRegistry.blockPosKey(10, 64, -20)));

        assertTrue(r.unfreeze("b1"));
        assertFalse(r.unfreeze("b1"));
        assertFalse(r.unfreeze("x9"));
        assertFalse(r.isBlockEntityFrozen(OW, FreezeRegistry.blockPosKey(10, 64, -20)));
        assertEquals(List.of(
                new FreezeRegistry.FrozenEntry("c1", FreezeRegistry.Target.CHUNK, OW, 3, 0, -4, ""),
                new FreezeRegistry.FrozenEntry("c2", FreezeRegistry.Target.CHUNK, NETHER, 3, 0, -4, "")), r.list());
    }

    @Test
    void chunkFreezeCoversItsBlocks() {
        FreezeRegistry r = new FreezeRegistry();
        r.freezeChunk(OW, 3, -4);
        assertTrue(r.isChunkFrozen(OW, FreezeRegistry.chunkKey(3, -4)));
        assertFalse(r.isChunkFrozen(OW, FreezeRegistry.chunkKey(-4, 3)));
        assertFalse(r.isChunkFrozen(OW, FreezeRegistry.chunkKey(3, -3)));
        assertFalse(r.isChunkFrozen(NETHER, FreezeRegistry.chunkKey(3, -4)));
        assertFalse(r.isBlockEntityFrozen(OW, FreezeRegistry.blockPosKey(48, 64, -64)));
    }

    @Test
    void blockPosKeysOfNearbyBlocksDiffer() {
        assertNotEquals(FreezeRegistry.blockPosKey(1, 2, 3), FreezeRegistry.blockPosKey(1, 3, 2));
        assertNotEquals(FreezeRegistry.blockPosKey(-1, 64, 0), FreezeRegistry.blockPosKey(0, 64, -1));
    }

    @Test
    void clearEmptiesAndAnyFrozenFalse() {
        FreezeRegistry r = new FreezeRegistry();
        r.freezeChunk(OW, 0, 0);
        r.freezeBlockEntity(OW, 1, 2, 3, "mod:x");
        r.clear();
        assertFalse(r.anyFrozen());
        assertEquals(List.of(), r.list());
        assertFalse(r.isChunkFrozen(OW, FreezeRegistry.chunkKey(0, 0)));
        assertFalse(r.isBlockEntityFrozen(OW, FreezeRegistry.blockPosKey(1, 2, 3)));
    }

    @Test
    void dimensionViewAnswersWithoutLookingAnythingUpAgain() {
        FreezeRegistry r = new FreezeRegistry();
        assertNull(r.frozenIn(OW), "nothing frozen: no view at all");
        r.freezeChunk(OW, 3, -4);
        r.freezeBlockEntity(OW, 10, 64, -20, "mod:pipe");
        FreezeRegistry.DimensionFreezes ow = r.frozenIn(OW);
        assertSame(ow, r.frozenIn(OW), "the same read-only copy until the next change");
        assertNull(r.frozenIn(NETHER));
        assertTrue(ow.isChunkFrozen(FreezeRegistry.chunkKey(3, -4)));
        assertFalse(ow.isChunkFrozen(FreezeRegistry.chunkKey(3, -3)));
        assertTrue(ow.isBlockEntityFrozen(FreezeRegistry.blockPosKey(10, 64, -20)));
        assertFalse(ow.isBlockEntityFrozen(FreezeRegistry.blockPosKey(10, 65, -20)));
    }

    @Test
    void viewIsRebuiltOnEveryChange() {
        FreezeRegistry r = new FreezeRegistry();
        String c = r.freezeChunk(OW, 0, 0);
        FreezeRegistry.DimensionFreezes before = r.frozenIn(OW);
        r.freezeChunk(OW, 1, 0);
        FreezeRegistry.DimensionFreezes after = r.frozenIn(OW);
        assertFalse(before.isChunkFrozen(FreezeRegistry.chunkKey(1, 0)), "an old copy never changes");
        assertTrue(after.isChunkFrozen(FreezeRegistry.chunkKey(1, 0)));
        r.unfreeze(c);
        assertFalse(r.frozenIn(OW).isChunkFrozen(FreezeRegistry.chunkKey(0, 0)));
        assertTrue(r.frozenIn(OW).isChunkFrozen(FreezeRegistry.chunkKey(1, 0)));
        r.clear();
        assertNull(r.frozenIn(OW));
    }

    @Test
    void manyFreezesAllFound() {
        FreezeRegistry r = new FreezeRegistry();
        for (int i = -50; i < 50; i++) {
            r.freezeChunk(OW, i * 7, -i * 3);
            r.freezeBlockEntity(OW, i * 5, i, -i * 11, "mod:x");
        }
        FreezeRegistry.DimensionFreezes ow = r.frozenIn(OW);
        for (int i = -50; i < 50; i++) {
            assertTrue(ow.isChunkFrozen(FreezeRegistry.chunkKey(i * 7, -i * 3)));
            assertTrue(ow.isBlockEntityFrozen(FreezeRegistry.blockPosKey(i * 5, i, -i * 11)));
            assertFalse(ow.isChunkFrozen(FreezeRegistry.chunkKey(i * 7 + 1, -i * 3)));
        }
    }

    @Test
    void lookupsNeverWaitForALock() throws Exception {
        FreezeRegistry r = new FreezeRegistry();
        r.freezeChunk(OW, 3, -4);
        CountDownLatch held = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        Thread holder = new Thread(() -> {
            synchronized (r) {
                held.countDown();
                try {
                    release.await(10, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
        });
        holder.start();
        try {
            assertTrue(held.await(5, TimeUnit.SECONDS));
            assertTimeoutPreemptively(Duration.ofSeconds(2), () -> {
                assertTrue(r.isChunkFrozen(OW, FreezeRegistry.chunkKey(3, -4)));
                assertFalse(r.isBlockEntityFrozen(OW, FreezeRegistry.blockPosKey(1, 2, 3)));
                assertTrue(r.frozenIn(OW).isChunkFrozen(FreezeRegistry.chunkKey(3, -4)));
            });
        } finally {
            release.countDown();
            holder.join();
        }
    }
}
