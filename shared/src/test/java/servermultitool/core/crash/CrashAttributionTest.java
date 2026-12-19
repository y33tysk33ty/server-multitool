package servermultitool.core.crash;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import org.junit.jupiter.api.Test;
import servermultitool.core.lag.PackageModIndex;

class CrashAttributionTest {
    private static final Function<String, Optional<String>> NO_MIXIN = k -> Optional.empty();

    private static final PackageModIndex IDX = PackageModIndex.of(Map.of(
            "com.example.machines", "examplemachines",
            "net.minecraft", "minecraft",
            "net.minecraftforge", "forge",
            "servermultitool", "servermultitool",
            "net.p3pp3rf1y.sophisticatedcore", "sophisticatedcore",
            "net.p3pp3rf1y.sophisticatedstorage", "sophisticatedstorage"));

    private static StackTraceElement f(String cls, String method) {
        return new StackTraceElement(cls, method, "X.java", 10);
    }

    private static Throwable thrown(String msg, StackTraceElement... frames) {
        RuntimeException e = new RuntimeException(msg);
        e.setStackTrace(frames);
        return e;
    }

    @Test
    void tickingBlockEntityCrashNamesItsMod() {
        Throwable t = thrown("boom",
                f("com.example.machines.Grinder", "tick"),
                f("net.minecraft.world.level.chunk.LevelChunk$BoundTickingBlockEntity", "tick"),
                f("net.minecraft.server.MinecraftServer", "tickServer"));
        ModGuess g = CrashAttribution.attribute(t, IDX, NO_MIXIN);
        assertEquals("examplemachines", g.modId());
        assertTrue(g.confidence() == CrashConfidence.CERTAIN || g.confidence() == CrashConfidence.LIKELY);
    }

    @Test
    void plumbingFramesAreSkipped() {
        Throwable t = thrown("x",
                f("java.util.HashMap", "get"),
                f("jdk.internal.Foo", "bar"),
                f("org.spongepowered.asm.Thing", "go"),
                f("cpw.mods.modlauncher.Launcher", "run"),
                f("net.minecraft.server.MinecraftServer", "tickServer"),
                f("servermultitool.mc.Hook", "onTick"),
                f("com.example.machines.Grinder", "tick"));
        ModGuess g = CrashAttribution.attribute(t, IDX, NO_MIXIN);
        assertEquals("examplemachines", g.modId());
        assertEquals(List.of("com.example.machines.Grinder"),
                g.topFrames().stream().map(StackTraceElement::getClassName).toList());
    }

    @Test
    void mixinHandlerFrameCreditsMixinOwner() {
        Throwable t = thrown("x",
                f("net.minecraft.world.entity.Entity", "tick"),
                f("net.minecraft.world.entity.Entity", "handler$zzk000$tick"),
                f("net.minecraft.server.MinecraftServer", "tickServer"));
        Function<String, Optional<String>> owner = k ->
                k.equals("net.minecraft.world.entity.Entity#handler$zzk000$tick")
                        ? Optional.of("mixinmod") : Optional.empty();
        ModGuess g = CrashAttribution.attribute(t, IDX, owner);
        assertEquals("mixinmod", g.modId());
    }

    @Test
    void mixinOwnerIgnoredForNormalMethods() {
        Throwable t = thrown("x", f("net.minecraft.world.entity.Entity", "tick"));
        ModGuess g = CrashAttribution.attribute(t, IDX, k -> Optional.of("mixinmod"));
        assertEquals("unknown", g.modId());
    }

    @Test
    void unknownWhenOnlyVanilla() {
        Throwable t = thrown("x",
                f("net.minecraft.world.entity.Entity", "tick"),
                f("net.minecraft.server.MinecraftServer", "tickServer"),
                f("java.lang.Thread", "run"));
        ModGuess g = CrashAttribution.attribute(t, IDX, NO_MIXIN);
        assertEquals("unknown", g.modId());
        assertEquals(CrashConfidence.POSSIBLE, g.confidence());
    }

    @Test
    void servermultitoolCountsWhenAloneButNotWhenAnotherModPresent() {
        Throwable alone = thrown("x", f("servermultitool.core.Foo", "bar"));
        assertEquals("servermultitool", CrashAttribution.attribute(alone, IDX, NO_MIXIN).modId());
    }

    @Test
    void causeChainIsFollowed() {
        Throwable cause = thrown("inner",
                f("net.minecraft.world.Containers", "dropItem"),
                f("com.example.machines.Grinder", "tick"));
        RuntimeException outer = new RuntimeException("Ticking block entity", cause);
        outer.setStackTrace(new StackTraceElement[] {
                f("net.minecraft.server.MinecraftServer", "tickServer")});
        ModGuess g = CrashAttribution.attribute(outer, IDX, NO_MIXIN);
        assertEquals("examplemachines", g.modId());
        assertEquals(CrashConfidence.LIKELY, g.confidence());
    }

    @Test
    void ambiguousPackageOnlyDeeperModIsPossible() {
        PackageModIndex idx = PackageModIndex.fromModPackages(Map.of(
                "a", java.util.Set.of("com.shared"),
                "b", java.util.Set.of("com.shared"),
                "c", java.util.Set.of("com.deep")));
        Throwable t = thrown("x", f("com.shared.Foo", "x"), f("com.deep.Bar", "y"));
        ModGuess g = CrashAttribution.attribute(t, idx, NO_MIXIN);
        assertEquals("c", g.modId());
        assertEquals(CrashConfidence.POSSIBLE, g.confidence());
    }

    @Test
    void freezeSamplesMostCommonMod() {
        List<StackTraceElement[]> samples = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            samples.add(new StackTraceElement[] {
                    f("net.minecraft.world.Containers", "dropItem"),
                    f("net.p3pp3rf1y.sophisticatedcore.util.InventoryHelper", "dropItem")});
        }
        samples.add(new StackTraceElement[] {f("com.example.machines.Grinder", "tick")});
        ModGuess g = CrashAttribution.attributeSamples(samples, IDX, NO_MIXIN);
        assertEquals("sophisticatedcore", g.modId());
        assertEquals(CrashConfidence.LIKELY, g.confidence());
        assertEquals(List.of("examplemachines"), g.runnersUp());
    }

    @Test
    void freezeSamplesEveryoneAgreeingIsCertain() {
        StackTraceElement[] s = {f("com.example.machines.Grinder", "tick")};
        ModGuess g = CrashAttribution.attributeSamples(List.<StackTraceElement[]>of(s, s), IDX, NO_MIXIN);
        assertEquals(CrashConfidence.CERTAIN, g.confidence());
    }

    @Test
    void freezeSamplesLowShareIsPossible() {
        List<StackTraceElement[]> samples = List.of(
                new StackTraceElement[] {f("com.example.machines.Grinder", "tick")},
                new StackTraceElement[] {f("net.p3pp3rf1y.sophisticatedcore.A", "a")},
                new StackTraceElement[] {f("net.p3pp3rf1y.sophisticatedstorage.B", "b")});
        ModGuess g = CrashAttribution.attributeSamples(samples, IDX, NO_MIXIN);
        assertEquals(CrashConfidence.POSSIBLE, g.confidence());
        assertEquals(2, g.runnersUp().size());
    }

    @Test
    void freezeSamplesWithNoGameOrModFramesAreUnknown() {
        ModGuess g = CrashAttribution.attributeSamples(
                List.<StackTraceElement[]>of(new StackTraceElement[] {f("java.lang.Thread", "sleep")}), IDX, NO_MIXIN);
        assertEquals("unknown", g.modId());
    }

    private static List<StackTraceElement[]> vanillaFreeze() {
        StackTraceElement[] s = {
                f("net.minecraft.world.item.ItemStack", "m_41741_"),
                f("net.minecraft.world.entity.item.ItemEntity", "lambda$m_32070_$1"),
                f("net.minecraft.world.level.Level", "m_260792_"),
                f("net.minecraft.world.level.entity.EntitySection", "m_188348_"),
                f("net.minecraft.server.MinecraftServer", "m_5705_")};
        return List.of(s, s, s, s, s);
    }

    @Test
    void freezeSamplesAllVanillaNameMinecraftItselfWithFrames() {
        ModGuess g = CrashAttribution.attributeSamples(vanillaFreeze(), IDX, NO_MIXIN);
        assertEquals("minecraft", g.modId());
        assertEquals(CrashConfidence.POSSIBLE, g.confidence());
        assertEquals(3, g.topFrames().size());
        assertEquals("ItemStack", g.topFrames().get(0).getClassName().substring(g.topFrames().get(0).getClassName().lastIndexOf('.') + 1));
        FreezeFindings f = FreezeAnalysis.analyse(vanillaFreeze(), IDX, NO_MIXIN, x -> Optional.empty(), 20_000);
        assertEquals("ItemStack code", f.doing());
        assertEquals(CrashFingerprint.of(g, "FREEZE"),
                CrashFingerprint.of(CrashAttribution.attributeSamples(vanillaFreeze(), IDX, NO_MIXIN), "FREEZE"));
    }

    @Test
    void readableNamesForObfuscatedAndLambdaFrames() {
        assertEquals("ItemEntity code", FreezeAnalysis.plain(f("net.minecraft.world.entity.item.ItemEntity", "m_32070_")));
        assertEquals("ItemEntity.mergeWithNeighbours",
                FreezeAnalysis.plain(f("net.minecraft.world.entity.item.ItemEntity", "lambda$mergeWithNeighbours$1")));
    }

    @Test
    void aRealChestFreezeCase() {
        StackTraceElement[] s = {
                f("net.minecraft.world.entity.item.ItemEntity", "<init>"),
                f("net.minecraft.world.Containers", "dropItemStack"),
                f("net.p3pp3rf1y.sophisticatedcore.util.InventoryHelper", "dropItem"),
                f("net.p3pp3rf1y.sophisticatedcore.util.InventoryHelper", "dropItems"),
                f("net.p3pp3rf1y.sophisticatedstorage.block.StorageBlockEntity", "dropContents"),
                f("net.minecraft.server.MinecraftServer", "tickServer")};
        ModGuess g = CrashAttribution.attributeSamples(List.<StackTraceElement[]>of(s, s, s), IDX, NO_MIXIN);
        assertEquals("sophisticatedcore", g.modId());
        assertEquals(List.of("sophisticatedstorage"), g.runnersUp());
        CrashFingerprint fp = CrashFingerprint.of(g, "FREEZE");
        assertEquals(List.of(
                "net.p3pp3rf1y.sophisticatedcore.util.InventoryHelper#dropItem",
                "net.p3pp3rf1y.sophisticatedcore.util.InventoryHelper#dropItems",
                "net.p3pp3rf1y.sophisticatedstorage.block.StorageBlockEntity#dropContents"),
                fp.topFrames());
    }

    @Test
    void fingerprintHasNoLineNumbers() {
        Throwable t = thrown("x", f("com.example.machines.Grinder", "tick"));
        CrashFingerprint fp = CrashFingerprint.of(CrashAttribution.attribute(t, IDX, NO_MIXIN), "java.lang.RuntimeException");
        assertEquals("examplemachines", fp.modId());
        assertEquals(List.of("com.example.machines.Grinder#tick"), fp.topFrames());
    }

    @Test
    void freezeFingerprintStableAcrossSampleOrderAndTiming() {
        String c = "net.p3pp3rf1y.sophisticatedcore.";
        StackTraceElement[] s1 = {f(c + "A", "a"), f(c + "B", "b"), f(c + "C", "c")};
        StackTraceElement[] s2 = {f(c + "B", "b"), f(c + "C", "c"), f(c + "D", "d")};
        StackTraceElement[] s3 = {f(c + "A", "a"), f(c + "B", "b"), f(c + "D", "d")};
        StackTraceElement[] s4 = {f(c + "E", "e"), f(c + "B", "b"), f(c + "C", "c")};
        CrashFingerprint one = CrashFingerprint.of(CrashAttribution.attributeSamples(
                List.<StackTraceElement[]>of(s1, s2, s3, s4), IDX, NO_MIXIN), "FREEZE");
        CrashFingerprint two = CrashFingerprint.of(CrashAttribution.attributeSamples(
                List.<StackTraceElement[]>of(s4, s3, s2, s1), IDX, NO_MIXIN), "FREEZE");
        assertEquals(one, two);
        assertEquals(List.of(c + "B#b", c + "C#c", c + "A#a"), one.topFrames());
    }
}
