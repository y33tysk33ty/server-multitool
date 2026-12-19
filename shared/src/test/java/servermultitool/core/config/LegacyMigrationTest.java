package servermultitool.core.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import servermultitool.core.alert.Channel;
import servermultitool.core.alert.ChannelSettings;
import servermultitool.core.alert.Severity;
import servermultitool.core.blocklog.BlockLogSettings;
import servermultitool.core.blocklog.BlockLogSettingsParser;
import servermultitool.core.crash.CrashSettings;
import servermultitool.core.crash.CrashSettingsParser;
import servermultitool.core.lag.LagSettings;
import servermultitool.core.module.ModuleSettingsParser;

class LegacyMigrationTest {
    private static final String URL = "https://discord.com/api/webhooks/123/secret-token-abc";

    @TempDir
    Path dir;

    private final List<String> warnings = new ArrayList<>();

    private static Map<String, ModuleSettingsParser<?>> modules() {
        Map<String, ModuleSettingsParser<?>> m = new LinkedHashMap<>();
        m.put("lag_detective", LagSettings::read);
        m.put("crash_detective", new CrashSettingsParser());
        return m;
    }

    private Path toml() {
        return dir.resolve("servermultitool.toml");
    }

    private Path folder() {
        return dir.resolve("servermultitool");
    }

    private void writeToml(String text) throws IOException {
        Files.writeString(toml(), text);
    }

    private LegacyMigration.Outcome run() {
        return LegacyMigration.run(dir, modules(), warnings::add);
    }

    private SmtSettings loadNew() {
        List<String> w = new ArrayList<>();
        SettingsLoader.Result r = SettingsLoader.tryLoad(folder(), modules(), Optional.empty(), w::add);
        assertTrue(r.unreadableFiles().isEmpty(), r.unreadableFiles().toString());
        assertTrue(w.isEmpty(), w.toString());
        return r.settings();
    }

    private static String fullToml(String webhookLine) {
        return "[permissions]\nfallbackOpLevel = 3\n"
                + "[alerts]\ndedupeCooldownSeconds = 120\n"
                + "[alerts.inGame]\nenabled = false\nminSeverity = \"CRITICAL\"\nmoduleOverrides = [\"lag_detective=INFO\"]\n"
                + "[alerts.discord]\nenabled = true\nminSeverity = \"INFO\"\n" + webhookLine
                + "[alerts.log]\nenabled = false\nminSeverity = \"WARNING\"\n"
                + "[activity]\nwindowSeconds = 600\nmaxEntries = 5000\npositionSampleTicks = 40\nareaRadiusBlocks = 64\n"
                + "[reports]\nmaxCount = 50\nmaxAgeDays = 10\n"
                + "[modules.lag_detective]\nenabled = false\nsustainedMsptThreshold = 60\nsustainedSeconds = 20\n"
                + "trendWindowMinutes = 60\ntrendDropTps = 4.0\ntrendRiseMspt = 20.0\ntrendMinMspt = 25.0\n"
                + "investigationSeconds = 40\ncooldownMinutes = 15\nsnapshotIntervalMinutes = 6\ncriticalTps = 12.0\n"
                + "criticalSharePercent = 50\nfixTokenMinutes = 12\ncullLeave = 7\n"
                + "protectedEntityTypes = [\"minecraft:villager\"]\nfreshItemGraceSeconds = 90\n"
                + "[modules.crash_detective]\nenabled = false\nfreezeSeconds = 30\nstillFrozenSeconds = 120\n"
                + "snapshotIntervalSeconds = 90\ncrashFlushSeconds = 5\nrepeatWindowDays = 14\nmemoryFullPercent = 80\n"
                + "crashSignMspt = 75.0\n";
    }

    @Test
    void migratesEveryKey() throws IOException {
        writeToml(fullToml("webhookUrl = \"" + URL + "\"\n"));
        assertEquals(LegacyMigration.Outcome.MIGRATED, run());
        assertTrue(warnings.isEmpty(), warnings.toString());
        SmtSettings s = loadNew();
        assertEquals(3, s.fallbackOpLevel());
        assertEquals(Duration.ofSeconds(120), s.dedupeCooldown());
        assertEquals(new ChannelSettings(false, Severity.CRITICAL, Map.of("lag_detective", Severity.INFO)),
                s.channels().get(Channel.IN_GAME));
        assertEquals(new ChannelSettings(true, Severity.INFO, Map.of()), s.channels().get(Channel.DISCORD));
        assertEquals(new ChannelSettings(false, Severity.WARNING, Map.of()), s.channels().get(Channel.LOG));
        assertEquals(Duration.ofSeconds(600), s.activityWindow());
        assertEquals(5000, s.activityMaxEntries());
        assertEquals(40, s.positionSampleTicks());
        assertEquals(64, s.areaRadiusBlocks());
        assertEquals(50, s.reportsMaxCount());
        assertEquals(Duration.ofDays(10), s.reportsMaxAge());
        assertEquals(Map.of("lag_detective", false, "crash_detective", false), s.moduleEnabled());
        assertEquals(new LagSettings(60, 20, 60, 4.0, 20.0, 25.0, 40, 15, 6, 12.0, 50, 12, 7,
                List.of("minecraft:villager"), 90), s.moduleSettings("lag_detective", LagSettings.class));
        assertEquals(new CrashSettings(30, 120, 90, 5, 14, 80, 75.0),
                s.moduleSettings("crash_detective", CrashSettings.class));
        for (String f : List.of("config.json", "lag-detective.json", "crash-detective.json")) {
            assertTrue(Files.readString(folder().resolve(f)).contains("\"_configVersion\": 1"), f);
        }
    }

    @Test
    void webhookBecomesMainDefault() throws IOException {
        writeToml(fullToml("webhookUrl = \"" + URL + "\"\n"));
        run();
        SmtSettings s = loadNew();
        assertEquals(Map.of("main", URL), s.webhooks());
        assertEquals("main", s.defaultWebhook());
        assertFalse(Files.readString(folder().resolve("config.json")).contains("webhookUrl"));
        assertFalse(Files.readString(folder().resolve("lag-detective.json")).contains("discord.com"));
    }

    @Test
    void emptyOrInvalidWebhookCreatesNone() throws IOException {
        for (String line : List.of("webhookUrl = \"\"\n", "webhookUrl = \"not a link\"\n", "")) {
            Files.deleteIfExists(dir.resolve("servermultitool.toml.old"));
            deleteTree(folder());
            warnings.clear();
            writeToml(fullToml(line));
            assertEquals(LegacyMigration.Outcome.MIGRATED, run());
            SmtSettings s = loadNew();
            assertTrue(s.webhooks().isEmpty(), line);
            assertEquals("", s.defaultWebhook(), line);
            assertFalse(Files.readString(folder().resolve("config.json")).contains("webhookUrl"), line);
        }
    }

    @Test
    void invalidOldValueBecomesDefault() throws IOException {
        writeToml("[modules.crash_detective]\nfreezeSeconds = 2\ncrashFlushSeconds = 5\n");
        assertEquals(LegacyMigration.Outcome.MIGRATED, run());
        CrashSettings c = loadNew().moduleSettings("crash_detective", CrashSettings.class);
        assertEquals(15, c.freezeSeconds());
        assertEquals(5, c.crashFlushSeconds());
        assertTrue(Files.readString(folder().resolve("crash-detective.json")).contains("\"freezeSeconds\": 15"));
    }

    @Test
    void oldFileRenamedNotDeleted() throws IOException {
        String text = fullToml("");
        writeToml(text);
        run();
        assertFalse(Files.exists(toml()));
        assertEquals(text, Files.readString(dir.resolve("servermultitool.toml.old")));
        assertFalse(Files.exists(dir.resolve("servermultitool.migrating")));
    }

    @Test
    void nothingToDoWithoutToml() {
        assertEquals(LegacyMigration.Outcome.NOTHING_TO_DO, run());
        assertFalse(Files.exists(folder()));
        assertTrue(warnings.isEmpty());
    }

    @Test
    void folderExistsSkipsMigration() throws IOException {
        String text = fullToml("webhookUrl = \"" + URL + "\"\n");
        writeToml(text);
        Files.createDirectories(folder());
        Files.writeString(folder().resolve("config.json"), "{ \"mine\": 1 }");
        assertEquals(LegacyMigration.Outcome.SKIPPED_FOLDER_EXISTS, run());
        assertEquals(text, Files.readString(toml()));
        assertEquals("{ \"mine\": 1 }", Files.readString(folder().resolve("config.json")));
        assertFalse(Files.exists(dir.resolve("servermultitool.toml.old")));
        assertEquals(List.of("config/servermultitool.toml is no longer read; settings are in config/servermultitool/"),
                warnings);
    }

    @Test
    void crashMidwayLeavesTomlAndReruns() throws IOException {
        String text = fullToml("");
        writeToml(text);
        Runnable crash = () -> {
            throw new IllegalStateException("simulated crash");
        };
        assertEquals(LegacyMigration.Outcome.FAILED, LegacyMigration.run(dir, modules(), warnings::add, crash));
        assertEquals(text, Files.readString(toml()));
        assertFalse(Files.exists(folder()));
        assertEquals(1, warnings.size(), warnings.toString());
        warnings.clear();
        assertEquals(LegacyMigration.Outcome.MIGRATED, run());
        assertFalse(Files.exists(toml()));
        assertEquals(3, loadNew().fallbackOpLevel());
    }

    @Test
    void failedMigrationUsesDefaultsInMemoryAndRetriesNextStart() throws IOException {
        String text = fullToml("webhookUrl = \"" + URL + "\"\n");
        writeToml(text);
        Runnable crash = () -> {
            throw new IllegalStateException("simulated crash");
        };
        SettingsLoader.Load first = SettingsLoader.load(dir, modules(), Optional.empty(), warnings::add, crash);
        assertEquals(LegacyMigration.Outcome.FAILED, first.migration());
        assertEquals(2, first.result().settings().fallbackOpLevel());
        assertTrue(first.result().settings().webhooks().isEmpty());
        assertFalse(Files.exists(folder()));
        assertEquals(1, warnings.size(), warnings.toString());
        assertTrue(warnings.get(0).contains("default settings"), warnings.get(0));
        assertTrue(warnings.get(0).contains("next start"), warnings.get(0));
        assertFalse(warnings.get(0).contains("secret-token"), warnings.get(0));

        // a /smt reload while the move still fails keeps the settings in force and creates nothing
        warnings.clear();
        SettingsLoader.Load reload = SettingsLoader.load(dir, modules(), Optional.of(first.result().settings()),
                warnings::add, crash);
        assertEquals(first.result().settings(), reload.result().settings());
        assertFalse(Files.exists(folder()));
        assertEquals(text, Files.readString(toml()));

        // the next start moves the settings after all
        warnings.clear();
        SettingsLoader.Load next = SettingsLoader.load(dir, modules(), Optional.empty(), warnings::add);
        assertEquals(LegacyMigration.Outcome.MIGRATED, next.migration());
        assertTrue(warnings.isEmpty(), warnings.toString());
        assertEquals(3, next.result().settings().fallbackOpLevel());
        assertEquals(Map.of("main", URL), next.result().settings().webhooks());
        assertTrue(Files.exists(folder().resolve("config.json")));
        assertFalse(Files.exists(toml()));
    }

    @Test
    void leftoverTempFolderIsReplaced() throws IOException {
        writeToml(fullToml(""));
        Path tmp = dir.resolve("servermultitool.migrating");
        Files.createDirectories(tmp);
        Files.writeString(tmp.resolve("junk.json"), "x");
        assertEquals(LegacyMigration.Outcome.MIGRATED, run());
        assertFalse(Files.exists(folder().resolve("junk.json")));
        assertFalse(Files.exists(tmp));
    }

    @Test
    void unreadableTomlFailsAndStaysPut() throws IOException {
        writeToml("this is [not valid = toml\n\"" + URL + "\"");
        assertEquals(LegacyMigration.Outcome.FAILED, run());
        assertTrue(Files.exists(toml()));
        assertFalse(Files.exists(folder()));
        assertEquals(1, warnings.size(), warnings.toString());
        assertFalse(warnings.get(0).contains("secret-token"), warnings.get(0));
    }

    @Test
    void unknownOldKeysCarryOver() throws IOException {
        writeToml("[alerts]\nmystery = 5\n[modules.lag_detective]\nsomethingNew = true\n");
        assertEquals(LegacyMigration.Outcome.MIGRATED, run());
        assertTrue(Files.readString(folder().resolve("config.json")).contains("\"mystery\": 5"));
        assertTrue(Files.readString(folder().resolve("lag-detective.json")).contains("\"somethingNew\": true"));
    }

    @Test
    void noUrlInAnyWarning() throws IOException {
        String bad = "https://bad host/secret-token-abc"; // not a valid URI
        writeToml(fullToml("webhookUrl = \"" + bad + "\"\n") + "[extra]\nx = 1\n");
        run();
        assertFalse(warnings.isEmpty(), "the invalid link must give a warning, or this test checks nothing");
        for (String w : warnings) {
            assertFalse(w.contains("secret-token"), w);
            assertFalse(w.contains("bad host"), w);
        }
        // a webhookUrl of the wrong type is dropped as well, without echoing it
        deleteTreeQuiet();
        writeToml("[alerts.discord]\nwebhookUrl = 12345\n");
        warnings.clear();
        run();
        assertFalse(warnings.isEmpty(), "the non-text link must give a warning, or this test checks nothing");
        for (String w : warnings) {
            assertFalse(w.contains("12345"), w);
        }
        assertFalse(Files.readString(folder().resolve("config.json")).contains("webhookUrl"));
    }

    @Test
    void discordSwitchedOffStaysOff() throws IOException {
        // 0.0.4 turns Discord on by default; an owner who had it off in 0.0.3 keeps it off
        writeToml("[alerts.discord]\nenabled = false\nwebhookUrl = \"" + URL + "\"\n");
        assertEquals(LegacyMigration.Outcome.MIGRATED, run());
        SmtSettings s = loadNew();
        assertFalse(s.channels().get(Channel.DISCORD).enabled());
        assertEquals(Map.of("main", URL), s.webhooks());
    }

    @Test
    void migratingFromInvalidEnumIsRepaired() throws IOException {
        writeToml("[alerts.log]\nminSeverity = \"LOUD\"\n");
        run();
        assertEquals(Severity.INFO, loadNew().channels().get(Channel.LOG).minSeverity());
    }

    @Test
    void migratedServerGetsDefaultBlockLogFile() throws IOException {
        Map<String, ModuleSettingsParser<?>> withBlockLog = new LinkedHashMap<>(modules());
        withBlockLog.put("block_log", new BlockLogSettingsParser());
        writeToml(fullToml("webhookUrl = \"" + URL + "\"\n"));
        assertEquals(LegacyMigration.Outcome.MIGRATED, LegacyMigration.run(dir, withBlockLog, warnings::add));
        assertTrue(warnings.isEmpty(), warnings.toString());
        String text = Files.readString(folder().resolve("block-log.json"));
        assertTrue(text.contains("\"retentionDays\": 14"), text);
        assertTrue(text.contains("\"rollback\": {"), text); // Block Log's one alert
        List<String> w = new ArrayList<>();
        SettingsLoader.Result r = SettingsLoader.tryLoad(folder(), withBlockLog, Optional.empty(), w::add);
        assertTrue(r.unreadableFiles().isEmpty(), r.unreadableFiles().toString());
        assertTrue(w.isEmpty(), w.toString());
        assertEquals(BlockLogSettings.DEFAULTS, r.settings().moduleSettings("block_log", BlockLogSettings.class));
        assertEquals(false, r.settings().moduleEnabled().get("block_log")); // new tools start off
    }

    private void deleteTreeQuiet() throws IOException {
        deleteTree(folder());
        Files.deleteIfExists(dir.resolve("servermultitool.toml.old"));
    }

    private static void deleteTree(Path p) throws IOException {
        if (!Files.exists(p)) {
            return;
        }
        try (var walk = Files.walk(p)) {
            for (Path x : walk.sorted(java.util.Comparator.reverseOrder()).toList()) {
                Files.delete(x);
            }
        }
    }
}
