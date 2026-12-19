package servermultitool.core.crash;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import org.junit.jupiter.api.Test;
import servermultitool.core.lag.PackageModIndex;

class FreezeAnalysisTest {
    private static final Function<String, Optional<String>> NO_MIXIN = k -> Optional.empty();
    private static final PackageModIndex IDX = PackageModIndex.of(Map.of(
            "net.minecraft", "minecraft",
            "servermultitool", "servermultitool",
            "net.p3pp3rf1y.sophisticatedcore", "sophisticatedcore",
            "net.p3pp3rf1y.sophisticatedstorage", "sophisticatedstorage"));

    private static StackTraceElement f(String cls, String method) {
        return new StackTraceElement(cls, method, "X.java", 10);
    }

    private static StackTraceElement[] chestSample() {
        return new StackTraceElement[] {
                f("net.minecraft.world.level.Level", "addFreshEntity"),
                f("net.minecraft.world.Containers", "dropItemStack"),
                f("net.p3pp3rf1y.sophisticatedcore.util.InventoryHelper", "dropItem"),
                f("net.p3pp3rf1y.sophisticatedcore.util.InventoryHelper", "dropItems"),
                f("net.p3pp3rf1y.sophisticatedstorage.block.StorageBlockEntity", "dropContents"),
                f("net.minecraft.server.MinecraftServer", "tickServer")};
    }

    @Test
    void analysisNamesStuckModAndPlayer() {
        List<StackTraceElement[]> samples = List.of(chestSample(), chestSample(), chestSample());
        FreezeFindings f = FreezeAnalysis.analyse(samples, IDX, NO_MIXIN,
                g -> Optional.of(new ActivityHint(Optional.of("overworld 10 64 -20"), Optional.of("Steve"))),
                42_000);
        assertEquals("sophisticatedcore", f.guess().modId());
        assertEquals("InventoryHelper.dropItem", f.doing());
        assertEquals(Optional.of("overworld 10 64 -20"), f.where());
        assertEquals(Optional.of("Steve"), f.nearbyPlayer());
        assertEquals(42_000, f.frozenMillis());
    }

    @Test
    void noActivityMeansNoWhereOrPlayer() {
        FreezeFindings f = FreezeAnalysis.analyse(java.util.Collections.singletonList(chestSample()), IDX, NO_MIXIN,
                g -> Optional.empty(), 1);
        assertTrue(f.where().isEmpty());
        assertTrue(f.nearbyPlayer().isEmpty());
    }

    @Test
    void throwingActivityLookupAndNoSamplesNeverThrow() {
        FreezeFindings f = FreezeAnalysis.analyse(List.of(), IDX, NO_MIXIN, g -> { throw new IllegalStateException(); }, 5);
        assertEquals(ModGuess.UNKNOWN, f.guess().modId());
        assertEquals("", f.doing());
    }
}
