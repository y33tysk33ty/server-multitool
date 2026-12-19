package servermultitool.core.crash;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import servermultitool.core.activity.ActivityEntry;
import servermultitool.core.activity.ActivityType;
import servermultitool.core.text.Texts;

class FreezeActivityTest {
    private static final Texts T = Texts.loadDefault();
    private static final long NOW = 1_700_000_000_000L;
    private static final ModGuess CHEST = new ModGuess("sophisticatedstorage", CrashConfidence.LIKELY, List.of(),
            List.of());

    private static ActivityEntry e(String player, String target, long ago) {
        return new ActivityEntry(UUID.randomUUID(), player, ActivityType.BLOCK_BREAK, target, "minecraft:overworld",
                10, 64, -20, NOW - ago);
    }

    @Test
    void newestMatchingInteractionNamesPlaceAndPlayer() {
        List<ActivityEntry> entries = List.of(
                e("Alex", "sophisticatedstorage:chest", 50_000),
                e("Steve", "sophisticatedstorage:barrel", 20_000),
                e("Zed", "minecraft:stone", 1_000));
        ActivityHint h = FreezeActivity.hint(T, entries, CHEST, NOW, 300_000).orElseThrow();
        assertEquals(Optional.of("Steve"), h.player());
        assertEquals(Optional.of(T.get("crash.where.thing", "sophisticatedstorage:barrel", "Overworld 10/64/-20")),
                h.where());
    }

    @Test
    void tooOldOrOtherModsOrUnknownGiveNothing() {
        assertTrue(FreezeActivity.hint(T, List.of(e("Alex", "sophisticatedstorage:chest", 400_000)), CHEST, NOW,
                300_000).isEmpty());
        assertTrue(FreezeActivity.hint(T, List.of(e("Alex", "minecraft:chest", 1_000)), CHEST, NOW, 300_000)
                .isEmpty());
        ModGuess unknown = new ModGuess(ModGuess.UNKNOWN, CrashConfidence.POSSIBLE, List.of(), List.of());
        assertTrue(FreezeActivity.hint(T, List.of(e("Alex", "unknown:x", 1_000)), unknown, NOW, 300_000)
                .isEmpty());
        assertTrue(FreezeActivity.hint(T, null, CHEST, NOW, 300_000).isEmpty());
        assertTrue(FreezeActivity.hint(T, List.of(), null, NOW, 300_000).isEmpty());
    }

    @Test
    void minecraftGuessGetsNoActivityHint() {
        ModGuess vanilla = new ModGuess(ModGuess.MINECRAFT, CrashConfidence.POSSIBLE, List.of(), List.of());
        assertTrue(FreezeActivity.hint(T, List.of(e("Alex", "minecraft:stone", 1_000)), vanilla, NOW, 300_000)
                .isEmpty());
    }

    @Test
    void watchdogLimitFromServerProperties(@TempDir Path dir) throws Exception {
        Path p = dir.resolve("server.properties");
        Files.writeString(p, "#Minecraft server properties\nmotd=Hi\nmax-tick-time=60000\n");
        assertEquals(60_000, FreezeActivity.watchdogMillis(p));
        Files.writeString(p, "max-tick-time=-1\n");
        assertEquals(0, FreezeActivity.watchdogMillis(p));
        Files.writeString(p, "max-tick-time=0\n");
        assertEquals(0, FreezeActivity.watchdogMillis(p));
        Files.writeString(p, "max-tick-time=nonsense\n");
        assertEquals(60_000, FreezeActivity.watchdogMillis(p));
        Files.writeString(p, "motd=no limit line\n");
        assertEquals(60_000, FreezeActivity.watchdogMillis(p));
        assertEquals(60_000, FreezeActivity.watchdogMillis(dir.resolve("missing.properties")));
        assertEquals(0, FreezeActivity.watchdogMillis(-1));
        assertEquals(30_000, FreezeActivity.watchdogMillis(30_000));
    }
}
