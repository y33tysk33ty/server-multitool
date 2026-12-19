package servermultitool.core.lag;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;

class PackageModIndexTest {
    private static StackTraceElement frame(String cls, boolean nativeMethod) {
        return new StackTraceElement(cls, "m", "F.java", nativeMethod ? -2 : 1);
    }

    @Test
    void longestPrefixWins() {
        PackageModIndex index = PackageModIndex.of(Map.of("com.a", "x", "com.a.b", "y"));
        assertEquals(Optional.of("y"), index.modFor("com.a.b.C"));
        assertEquals(Optional.of("x"), index.modFor("com.a.D"));
        assertEquals(Optional.empty(), index.modFor("com.ab.E"));
        assertEquals(Optional.empty(), index.modFor("org.other.F"));
    }

    @Test
    void attributeSkipsIgnoredAndJdkFrames() {
        PackageModIndex index = PackageModIndex.of(Map.of("cyb0124.curvy_pipes", "curvy_pipes",
                "net.minecraft", "minecraft"));
        StackTraceElement[] frames = {
                frame("java.lang.Thread", false),
                frame("net.minecraft.X", false),
                frame("cyb0124.curvy_pipes.Mod", true),
                frame("net.minecraftforge.eventbus.Y", false)};
        assertEquals(Optional.of("curvy_pipes"), index.attribute(frames, PackageModIndex.DEFAULT_IGNORED));
    }

    @Test
    void attributeIsEmptyWhenOnlyIgnoredMods() {
        PackageModIndex index = PackageModIndex.of(Map.of("net.minecraft", "minecraft"));
        StackTraceElement[] frames = {frame("net.minecraft.X", false)};
        assertTrue(index.attribute(frames, Set.of("minecraft")).isEmpty());
    }

    @Test
    void ambiguousPackageMapsToNoMod() {
        PackageModIndex index = PackageModIndex.fromModPackages(Map.of(
                "a", Set.of("com.a", "com.shaded.lib"),
                "b", Set.of("com.b", "com.shaded.lib")));
        assertEquals(Optional.of("a"), index.modFor("com.a.X"));
        assertEquals(Optional.empty(), index.modFor("com.shaded.lib.Y"));
        StackTraceElement[] frames = {frame("com.shaded.lib.Y", false), frame("com.b.Z", false)};
        assertEquals(Optional.of("b"), index.attribute(frames, Set.of()));
    }

    @Test
    void vanillaPackagesNeverClaimedByMods() {
        PackageModIndex evilOnly = PackageModIndex.fromModPackages(Map.of("evil", Set.of("net.minecraft.world")));
        assertEquals(Optional.empty(), evilOnly.modFor("net.minecraft.world.Foo"));
        PackageModIndex both = PackageModIndex.fromModPackages(Map.of(
                "evil", Set.of("net.minecraft.world", "java.util"),
                "minecraft", Set.of("net.minecraft.world")));
        assertEquals(Optional.of("minecraft"), both.modFor("net.minecraft.world.Foo"));
        assertEquals(Optional.empty(), both.modFor("java.util.Bar"));
    }

    @Test
    void theNeoForgeLoaderIsNeverToBlame() {
        PackageModIndex index = PackageModIndex.fromModPackages(java.util.Map.of(
                "neoforge", java.util.Set.of("net.neoforged.neoforge.event"),
                "shady", java.util.Set.of("net.neoforged.neoforge.common", "shady.pipes")));
        assertEquals(java.util.Optional.empty(), index.modFor("net.neoforged.neoforge.common.X"));
        StackTraceElement[] frames = {new StackTraceElement("net.neoforged.neoforge.event.EventHooks", "fire", "f", 1),
                new StackTraceElement("shady.pipes.Ticker", "tick", "f", 2)};
        assertEquals(java.util.Optional.of("shady"), index.attribute(frames, PackageModIndex.DEFAULT_IGNORED));
    }

    @Test
    void neruinaIsNotBlamedForTheMobItWasTicking() {
        // Neruina runs every mob and machine inside its own code, so it is on the stack whatever is stuck
        PackageModIndex index = PackageModIndex.of(Map.of("com.bawnorton.neruina", "neruina", "com.slow", "slowmod"));
        StackTraceElement wrapper = new StackTraceElement("com.bawnorton.neruina.handler.TickHandler", "safelyTickEntities", null, 1);
        StackTraceElement guilty = new StackTraceElement("com.slow.Mob", "tick", null, 1);

        assertEquals(Optional.empty(),
                index.attribute(new StackTraceElement[] {wrapper}, PackageModIndex.DEFAULT_IGNORED));
        assertEquals(Optional.of("slowmod"),
                index.attribute(new StackTraceElement[] {wrapper, guilty}, PackageModIndex.DEFAULT_IGNORED));
    }
}
