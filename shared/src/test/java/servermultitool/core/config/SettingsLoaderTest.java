package servermultitool.core.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.electronwill.nightconfig.core.CommentedConfig;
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
import servermultitool.core.alert.AlertEvent;
import servermultitool.core.alert.Channel;
import servermultitool.core.alert.ChannelSettings;
import servermultitool.core.alert.DiscordMessage;
import servermultitool.core.alert.Severity;
import servermultitool.core.crash.CrashSettings;
import servermultitool.core.crash.CrashSettingsParser;
import servermultitool.core.lag.LagSettings;
import servermultitool.core.module.ModuleSettingsParser;

class SettingsLoaderTest {
    @TempDir
    Path dir;

    private final List<String> warnings = new ArrayList<>();

    private static Map<String, ModuleSettingsParser<?>> modules() {
        Map<String, ModuleSettingsParser<?>> m = new LinkedHashMap<>();
        m.put("lag_detective", LagSettings::read);
        m.put("crash_detective", new CrashSettingsParser());
        return m;
    }

    private Path folder() {
        return dir.resolve("servermultitool");
    }

    private SettingsLoader.Result load(Optional<SmtSettings> previous) {
        return SettingsLoader.tryLoad(folder(), modules(), previous, warnings::add);
    }

    private SmtSettings load() {
        return load(Optional.empty()).settings();
    }

    private void write(String file, String json) throws IOException {
        Files.createDirectories(folder());
        Files.writeString(folder().resolve(file), json);
    }

    private String read(String file) throws IOException {
        return Files.readString(folder().resolve(file));
    }

    /** The {@code //} lines directly above the first line containing {@code key}. */
    private static String commentAbove(String text, String key) {
        String[] lines = text.split("\n");
        for (int i = 0; i < lines.length; i++) {
            if (lines[i].contains(key)) {
                List<String> out = new ArrayList<>();
                for (int j = i - 1; j >= 0 && lines[j].trim().startsWith("//"); j--) {
                    out.add(0, lines[j].trim());
                }
                return String.join("\n", out);
            }
        }
        throw new AssertionError("no " + key);
    }

    // ---------------------------------------------------------------- brief tests

    @Test
    void freshFolderCreatesThreeCommentedFiles() throws IOException {
        SettingsLoader.Result r = load(Optional.empty());
        assertTrue(r.unreadableFiles().isEmpty());
        assertTrue(warnings.isEmpty(), warnings.toString());
        for (String f : List.of("config.json", "lag-detective.json", "crash-detective.json")) {
            String text = read(f);
            assertTrue(text.startsWith("{\n  // " + ConfigFile.VERSION_COMMENT + "\n  \"_configVersion\": 1,"), text);
            assertTrue(text.contains("/*"), f + " has no header");
            assertTrue(text.contains("/smt reload"), f + " header");
            assertTrue(text.contains("Comments you add may be lost when the mod adds new settings."), f);
        }
        String crash = read("crash-detective.json");
        assertTrue(commentAbove(crash, "\"freezeSeconds\"").contains("Allowed: 5-600. Default: 15."), crash);
        assertTrue(crash.contains("\"discordMessages\""), crash);
        assertTrue(crash.contains("\"startupClean\""), crash);
        assertFalse(crash.contains("\"lagTrend\""), crash);
        assertTrue(read("lag-detective.json").contains("\"lagTrend\""));
        String main = read("config.json");
        assertTrue(main.contains("\"test\""), main);
        assertTrue(main.contains("secret"), main);
        assertFalse(main.contains("\"freezeSeconds\""), main);
        // reading the created files again gives the same settings, no warnings and no rewrite
        assertEquals(r.settings(), load());
        assertTrue(warnings.isEmpty(), warnings.toString());
    }

    @Test
    void toolWithoutAlertsGetsNoDiscordMessages() throws IOException {
        Map<String, ModuleSettingsParser<?>> withBlockLog = new LinkedHashMap<>(modules());
        withBlockLog.put("block_log", new servermultitool.core.blocklog.BlockLogSettingsParser());
        // a tool with no alerts of its own (Block Log has the rollback alert since 0.0.6)
        withBlockLog.put("quiet_tool", new servermultitool.core.blocklog.BlockLogSettingsParser());
        SettingsLoader.Result r = SettingsLoader.tryLoad(folder(), withBlockLog, Optional.empty(), warnings::add);
        assertTrue(r.unreadableFiles().isEmpty());
        assertTrue(warnings.isEmpty(), warnings.toString());
        assertFalse(read("quiet-tool.json").contains("discordMessages"));
        assertTrue(read("block-log.json").contains("\"rollback\": {"), read("block-log.json"));
        assertTrue(read("lag-detective.json").contains("\"discordMessages\""));
        assertTrue(read("crash-detective.json").contains("\"discordMessages\""));
        assertTrue(read("config.json").contains("\"block_log\""));
        assertFalse(r.settings().moduleEnabled().get("block_log")); // off until the owner turns it on
    }

    @Test
    void aNewConfigHasOnlyLagAndCrashDetectiveOn() throws IOException {
        Map<String, ModuleSettingsParser<?>> all = new LinkedHashMap<>(modules());
        all.put("block_log", new servermultitool.core.blocklog.BlockLogSettingsParser());
        all.put("playtime", new servermultitool.core.blocklog.BlockLogSettingsParser());
        SettingsLoader.Result r = SettingsLoader.tryLoad(folder(), all, Optional.empty(), warnings::add);
        assertEquals(Map.of("lag_detective", true, "crash_detective", true, "block_log", false, "playtime", false),
                r.settings().moduleEnabled());
        String config = read("config.json");
        assertTrue(config.contains("Allowed: true or false. Default: false."), config);
        // what is written is read back the same on the next start
        SettingsLoader.Result again = SettingsLoader.tryLoad(folder(), all, Optional.empty(), warnings::add);
        assertEquals(r.settings().moduleEnabled(), again.settings().moduleEnabled());
    }

    @Test
    void anOwnerWhoTurnedAModuleOnKeepsItOn() throws IOException {
        Map<String, ModuleSettingsParser<?>> all = new LinkedHashMap<>(modules());
        all.put("block_log", new servermultitool.core.blocklog.BlockLogSettingsParser());
        SettingsLoader.tryLoad(folder(), all, Optional.empty(), warnings::add);
        Path config = folder().resolve("config.json");
        String text = Files.readString(config);
        int at = text.indexOf("\"block_log\"");
        int on = text.indexOf("\"enabled\": false", at);
        Files.writeString(config, text.substring(0, on) + "\"enabled\": true" + text.substring(on + 18));
        SettingsLoader.Result r = SettingsLoader.tryLoad(folder(), all, Optional.empty(), warnings::add);
        assertTrue(r.settings().moduleEnabled().get("block_log"));
    }

    @Test
    void everySettingHasAllowedOrDefaultComment() throws IOException {
        load();
        for (String f : List.of("config.json", "lag-detective.json", "crash-detective.json")) {
            String[] lines = read(f).split("\n");
            for (int i = 0; i < lines.length; i++) {
                String l = lines[i].trim();
                boolean leafKey = l.startsWith("\"") && !l.endsWith("{") && !l.startsWith("\"_configVersion\"");
                if (!leafKey) {
                    continue;
                }
                String above = lines[i - 1].trim();
                assertTrue(above.startsWith("// ") && above.contains("Default:"), f + ": no help above " + l);
            }
        }
    }

    /** The comment above the first line containing {@code key} after the first line containing {@code anchor}. */
    private static String commentAboveAfter(String text, String anchor, String key) {
        int at = text.indexOf(anchor);
        if (at < 0) {
            throw new AssertionError("no " + anchor);
        }
        int lineStart = text.lastIndexOf('\n', at) + 1;
        return commentAbove(text.substring(lineStart).replaceFirst("^[^\n]*\n", "\n"), key);
    }

    @Test
    void discordMessageHelpIsTrue() throws IOException {
        load();
        String crash = read("crash-detective.json");
        String lag = read("lag-detective.json");
        String enabled = commentAboveAfter(crash, "\"startupClean\": {", "\"enabled\"");
        assertTrue(enabled.contains("Only sent if the alert also passes alerts.discord minSeverity in config.json"
                + " (default WARNING), so INFO"), enabled);
        assertTrue(enabled.contains("events like startupClean need minSeverity INFO."), enabled);
        String healthy = commentAboveAfter(lag, "\"lagHealthy\": {", "\"enabled\"");
        assertTrue(healthy.contains("never sent to Discord"), healthy);
        assertTrue(healthy.contains("/smt alert test lagHealthy"), healthy);
        String quiet = commentAboveAfter(crash, "\"startupHardKillQuiet\": {", "\"enabled\"");
        assertTrue(quiet.contains("never sent to Discord"), quiet);
        String manual = commentAboveAfter(lag, "\"lagManual\": {", "\"enabled\"");
        assertTrue(manual.contains("/smt lag investigate"), manual);
        assertTrue(manual.contains("lagHealthy"), manual);

        String ping = commentAboveAfter(crash, "\"crash\": {", "\"ping\"");
        assertTrue(ping.contains("@everyone or @here"), ping);
        assertTrue(ping.contains("Empty = no ping line, nobody is pinged."), ping);
        assertFalse(ping.contains("built-in ping"), ping);

        String title = commentAboveAfter(crash, "\"crash\": {", "\"title\"");
        String text = commentAboveAfter(crash, "\"crash\": {", "\"text\"");
        assertTrue(title.contains("Write \\n for a new line."), title);
        assertTrue(text.contains("Write \\n for a new line."), text);
    }

    @Test
    void sectionsHaveTheirOwnComment() throws IOException {
        load();
        String main = read("config.json");
        assertTrue(commentAbove(main, "\"discordMessages\": {").contains("Discord message"), main);
        assertTrue(commentAbove(main, "\"lag_detective\": {").contains("lag-detective.json"), main);
        assertTrue(commentAbove(main, "\"crash_detective\": {").contains("crash-detective.json"), main);
        for (String f : List.of("lag-detective.json", "crash-detective.json")) {
            String text = read(f);
            assertTrue(commentAbove(text, "\"discordMessages\": {").contains("Discord message"), text);
        }
        // a comment the owner wrote on a section is kept
        write("config.json", main.replace("// " + commentAbove(main, "\"discordMessages\": {").substring(3)
                .split("\n")[0], "// my own note"));
        load();
        assertTrue(read("config.json").contains("// my own note"), read("config.json"));
    }

    @Test
    void textKeysServerAndDefaultWebhookHaveAllowedLine() throws IOException {
        load();
        String main = read("config.json");
        assertTrue(commentAbove(main, "\"server\"").contains("Allowed: any short text."), main);
        assertTrue(commentAbove(main, "\"defaultWebhook\"")
                .contains("Allowed: a webhook name from webhooks above, or \"\" for none."), main);
    }

    @Test
    void discordDefaults() {
        SmtSettings s = load();
        assertTrue(s.channels().get(Channel.DISCORD).enabled());
        assertTrue(s.webhooks().isEmpty());
        assertEquals("", s.defaultWebhook());
        assertEquals("", s.serverName());
        assertEquals(AlertEvent.values().length, s.discordMessages().size());
        assertEquals(DiscordMessage.DEFAULT, s.discordMessages().get(AlertEvent.CRASH));
    }

    @Test
    void moduleSettingsReadFromOwnFile() throws IOException {
        write("crash-detective.json", "{ \"freezeSeconds\": 30 }");
        SmtSettings s = load();
        assertEquals(30, s.moduleSettings("crash_detective", CrashSettings.class).freezeSeconds());
        assertTrue(warnings.isEmpty(), warnings.toString());
        assertTrue(read("crash-detective.json").contains("\"freezeSeconds\": 30"));
    }

    @Test
    void brokenModuleFileOnlyAffectsThatModule() throws IOException {
        write("crash-detective.json", "{ \"freezeSeconds\": 30, \"discordMessages\": { \"crash\": { \"ping\": \"<@&1>\" } } }");
        SmtSettings previous = load();
        assertEquals(30, previous.moduleSettings("crash_detective", CrashSettings.class).freezeSeconds());
        assertEquals("<@&1>", previous.discordMessages().get(AlertEvent.CRASH).ping());
        write("crash-detective.json", "{ \"freezeSeconds\": 45,, oops");
        String main = read("config.json").replace("\"fallbackOpLevel\": 2", "\"fallbackOpLevel\": 3");
        write("config.json", main);
        warnings.clear();
        SettingsLoader.Result r = load(Optional.of(previous));
        assertEquals(30, r.settings().moduleSettings("crash_detective", CrashSettings.class).freezeSeconds());
        assertEquals("<@&1>", r.settings().discordMessages().get(AlertEvent.CRASH).ping());
        assertEquals(3, r.settings().fallbackOpLevel());
        assertEquals(List.of("crash-detective.json"), r.unreadableFiles());
        assertEquals("{ \"freezeSeconds\": 45,, oops", read("crash-detective.json"));
        assertEquals(1, warnings.size(), warnings.toString());
        assertTrue(warnings.get(0).contains("crash-detective.json"), warnings.get(0));
    }

    @Test
    void brokenFileAtStartupGivesDefaults() throws IOException {
        write("config.json", "{ \"permissions\": { \"fallbackOpLevel\": 3 ");
        write("lag-detective.json", "not json");
        SettingsLoader.Result r = load(Optional.empty());
        assertEquals(2, warnings.size(), warnings.toString());
        assertEquals(List.of("config.json", "lag-detective.json"), r.unreadableFiles());
        assertEquals(2, r.settings().fallbackOpLevel());
        assertEquals(LagSettings.defaults(), r.settings().moduleSettings("lag_detective", LagSettings.class));
        assertEquals(CrashSettings.DEFAULTS, r.settings().moduleSettings("crash_detective", CrashSettings.class));
        assertTrue(r.settings().channels().get(Channel.DISCORD).enabled());
        assertEquals("{ \"permissions\": { \"fallbackOpLevel\": 3 ", read("config.json"));
        assertEquals("not json", read("lag-detective.json"));
        assertTrue(Files.exists(folder().resolve("crash-detective.json")));
    }

    @Test
    void brokenMainFileOnReloadKeepsPreviousMainPart() throws IOException {
        write("config.json", "{ \"server\": \"Survival\", \"permissions\": { \"fallbackOpLevel\": 4 } }");
        SmtSettings previous = load();
        write("config.json", "{ broken");
        write("crash-detective.json", "{ \"freezeSeconds\": 20 }");
        SettingsLoader.Result r = load(Optional.of(previous));
        assertEquals(List.of("config.json"), r.unreadableFiles());
        assertEquals("Survival", r.settings().serverName());
        assertEquals(4, r.settings().fallbackOpLevel());
        assertEquals(20, r.settings().moduleSettings("crash_detective", CrashSettings.class).freezeSeconds());
    }

    @Test
    void toStringHidesUrls() throws IOException {
        write("config.json", "{ \"alerts\": { \"discord\": { \"webhooks\": { \"staff\": \"https://x/y\" },"
                + " \"defaultWebhook\": \"staff\" } } }");
        SmtSettings s = load();
        assertEquals(Map.of("staff", "https://x/y"), s.webhooks());
        assertEquals("staff", s.defaultWebhook());
        String text = s.toString();
        assertTrue(text.contains("staff"), text);
        assertFalse(text.contains("https"), text);
    }

    @Test
    void ownerWebhooksSurviveRewrite() throws IOException {
        write("config.json", "{\n  // my note\n  \"alerts\": { \"discord\": { \"webhooks\": {"
                + " \"staff\": \"https://discord.com/api/webhooks/1/a\", \"logs\": \"https://discord.com/api/webhooks/2/b\""
                + " } } }\n}");
        SmtSettings s = load();
        String text = read("config.json");
        assertTrue(text.contains("\"staff\": \"https://discord.com/api/webhooks/1/a\""), text);
        assertTrue(text.contains("\"logs\": \"https://discord.com/api/webhooks/2/b\""), text);
        assertTrue(text.contains("\"defaultWebhook\""), text);
        assertEquals(List.of("staff", "logs"), new ArrayList<>(s.webhooks().keySet()));
        for (String w : warnings) {
            assertFalse(w.contains("discord.com"), w);
        }
    }

    // ---------------------------------------------------------------- main file values

    @Test
    void readsCustomValues() throws IOException {
        write("config.json", """
                {
                  "server": "Skyblock",
                  "permissions": { "fallbackOpLevel": 3 },
                  "alerts": {
                    "dedupeCooldownSeconds": 0,
                    "inGame": { "enabled": false, "minSeverity": "critical",
                                "moduleOverrides": [" lag_detective = CRITICAL ", "x=info"] },
                    "discord": { "enabled": false, "minSeverity": "INFO", "moduleOverrides": [],
                                 "webhooks": {}, "defaultWebhook": "" },
                    "log": { "enabled": false, "minSeverity": "CRITICAL", "moduleOverrides": [] }
                  },
                  "activity": { "windowSeconds": 60, "maxEntries": 5000, "positionSampleTicks": 40,
                                "areaRadiusBlocks": 64 },
                  "reports": { "maxCount": 10, "maxAgeDays": 7 },
                  "modules": { "lag_detective": { "enabled": false } },
                  "discordMessages": { "test": { "title": "Hello {server}" } }
                }
                """);
        SmtSettings s = load();
        assertTrue(warnings.isEmpty(), warnings.toString());
        assertEquals("Skyblock", s.serverName());
        assertEquals(3, s.fallbackOpLevel());
        assertEquals(Duration.ZERO, s.dedupeCooldown());
        assertEquals(new ChannelSettings(false, Severity.CRITICAL,
                Map.of("lag_detective", Severity.CRITICAL, "x", Severity.INFO)), s.channels().get(Channel.IN_GAME));
        assertEquals(new ChannelSettings(false, Severity.INFO, Map.of()), s.channels().get(Channel.DISCORD));
        assertEquals(new ChannelSettings(false, Severity.CRITICAL, Map.of()), s.channels().get(Channel.LOG));
        assertEquals(Duration.ofSeconds(60), s.activityWindow());
        assertEquals(5000, s.activityMaxEntries());
        assertEquals(40, s.positionSampleTicks());
        assertEquals(64, s.areaRadiusBlocks());
        assertEquals(10, s.reportsMaxCount());
        assertEquals(Duration.ofDays(7), s.reportsMaxAge());
        assertEquals(Map.of("lag_detective", false, "crash_detective", true), s.moduleEnabled());
        assertEquals("Hello {server}", s.discordMessages().get(AlertEvent.TEST).title());
    }

    @Test
    void badValuesFallBackAndStayInFile() throws IOException {
        write("config.json", """
                { "permissions": { "fallbackOpLevel": 9 },
                  "alerts": { "inGame": { "minSeverity": "loud", "enabled": "yes",
                              "moduleOverrides": ["lag_detective", "x=nope", "good=CRITICAL"] } } }
                """);
        SmtSettings s = load();
        assertEquals(2, s.fallbackOpLevel());
        assertEquals(Severity.WARNING, s.channels().get(Channel.IN_GAME).minSeverity());
        assertTrue(s.channels().get(Channel.IN_GAME).enabled());
        assertEquals(Map.of("good", Severity.CRITICAL), s.channels().get(Channel.IN_GAME).moduleOverrides());
        assertEquals(5, warnings.size(), warnings.toString());
        String text = read("config.json");
        assertTrue(text.contains("\"fallbackOpLevel\": 9"), text);
        assertTrue(text.contains("\"loud\""), text);
    }

    @Test
    void negativeCooldownFallsBackButLargeIsAllowed() throws IOException {
        write("config.json", "{ \"alerts\": { \"dedupeCooldownSeconds\": -5 } }");
        assertEquals(Duration.ofSeconds(300), load().dedupeCooldown());
        assertEquals(1, warnings.size());
        write("config.json", "{ \"alerts\": { \"dedupeCooldownSeconds\": 99999999 } }");
        assertEquals(Duration.ofSeconds(99999999), load().dedupeCooldown());
    }

    @Test
    void nonTextWebhookIsIgnoredWithoutEchoingIt() throws IOException {
        write("config.json", "{ \"alerts\": { \"discord\": { \"webhooks\": { \"a\": 5, \"b\": \"https://secret.invalid/t\" },"
                + " \"defaultWebhook\": 12 } } }");
        SmtSettings s = load();
        assertEquals(Map.of("b", "https://secret.invalid/t"), s.webhooks());
        assertEquals("", s.defaultWebhook());
        assertEquals(2, warnings.size(), warnings.toString());
        for (String w : warnings) {
            assertFalse(w.contains("secret.invalid"), w);
        }
    }

    @Test
    void linkShapedWebhookNamesAreNeverEchoed() throws IOException {
        write("config.json", "{ \"alerts\": { \"discord\": {"
                + " \"https://discord.com/api/webhooks/9/SECRET\": \"stray\","
                + " \"webhooks\": { \"https://discord.com/api/webhooks/1/SECRET\": \"staff\","
                + " \"discord.com/api/webhooks/2/SECRET\": 5, \"ok\": [] } },"
                + " \"log\": { \"moduleOverrides\": [\"https://discord.com/api/webhooks/3/SECRET\"] } },"
                + " \"modules\": { \"x/y/SECRET\": 1 } }");
        SmtSettings s = load();
        assertEquals(4, warnings.size(), warnings.toString());
        assertEquals("config: config.json: alerts.discord.webhooks: a webhook name looks like a link; put the name"
                + " first and the link after the colon", warnings.get(0));
        assertTrue(warnings.get(1).contains("webhooks.ok must be text"), warnings.get(1));
        assertTrue(warnings.get(2).contains("entry (looks like a link) ignored"), warnings.get(2));
        assertEquals("config: config.json has keys this version does not use (ignored): alerts.discord.<looks like a"
                + " link>, modules.<looks like a link>", warnings.get(3));
        List<String> all = new ArrayList<>(warnings);
        all.add(s.toString());
        for (String w : all) {
            assertFalse(w.contains("SECRET"), w);
            assertFalse(w.contains("discord.com"), w);
        }
    }

    @Test
    void unknownKeysWarnOncePerFile() throws IOException {
        write("config.json", "{ \"extra\": 1, \"alerts\": { \"discord\": { \"webhooks\": { \"any\": \"x\" } } } }");
        write("lag-detective.json", "{ \"oldKey\": true }");
        load();
        assertEquals(2, warnings.size(), warnings.toString());
        assertTrue(warnings.get(0).contains("config.json") && warnings.get(0).contains("extra"), warnings.get(0));
        assertFalse(warnings.get(0).contains("webhooks"), warnings.get(0));
        assertTrue(warnings.get(1).contains("lag-detective.json") && warnings.get(1).contains("oldKey"),
                warnings.get(1));
    }

    @Test
    void throwingParserFallsBackToDefaults() throws IOException {
        Map<String, ModuleSettingsParser<?>> m = new LinkedHashMap<>();
        m.put("m", rd -> {
            if (rd.intKey("n", 5, 0, 9, "0-9", "N.") == 7) {
                throw new IllegalStateException("bad");
            }
            return "defaults";
        });
        write("m.json", "{ \"n\": 7 }");
        write("config.json", "{ \"permissions\": { \"fallbackOpLevel\": 3 } }");
        SettingsLoader.Result r = SettingsLoader.tryLoad(folder(), m, Optional.empty(), warnings::add);
        assertTrue(r.unreadableFiles().isEmpty());
        assertEquals(3, r.settings().fallbackOpLevel());
        assertEquals("defaults", r.settings().moduleSettings("m", String.class));
        assertEquals(1, warnings.size(), warnings.toString());
        assertTrue(warnings.get(0).contains("m.json"), warnings.get(0));
    }

    // ---------------------------------------------------------------- a value where a section is expected (C1)

    private void clearFolder() throws IOException {
        if (!Files.exists(folder())) {
            return;
        }
        try (var walk = Files.walk(folder())) {
            for (Path x : walk.sorted(java.util.Comparator.reverseOrder()).toList()) {
                Files.delete(x);
            }
        }
    }

    @Test
    void valueWhereSectionExpectedKeepsLoading() throws IOException {
        String[][] cases = {
                {"config.json", "{\"alerts\":\"x\"}", "alerts"},
                {"config.json", "{\"discordMessages\":[]}", "discordMessages"},
                {"config.json", "{\"discordMessages\":{\"test\":\"off\"}}", "discordMessages.test"},
                {"config.json", "{\"alerts\":{\"discord\":true}}", "alerts.discord"},
                {"config.json", "{\"permissions\":2}", "permissions"},
                {"config.json", "{\"modules\":[]}", "modules"},
                {"crash-detective.json", "{\"discordMessages\":\"x\"}", "discordMessages"},
                {"crash-detective.json", "{\"discordMessages\":{\"crash\":false}}", "discordMessages.crash"},
                {"lag-detective.json", "{\"discordMessages\":{\"lagTrend\":7}}", "discordMessages.lagTrend"},
        };
        for (String[] c : cases) {
            clearFolder();
            warnings.clear();
            String file = c[0];
            write(file, c[1]);
            // another file with an owner value: it must still apply
            boolean mainBroken = file.equals("config.json");
            if (mainBroken) {
                write("crash-detective.json", "{ \"freezeSeconds\": 30 }");
            } else {
                write("config.json", "{ \"server\": \"Survival\" }");
            }
            SettingsLoader.Result r = load(Optional.empty());
            SmtSettings s = r.settings();
            String label = file + " " + c[1];
            assertTrue(r.unreadableFiles().isEmpty(), label + " " + r.unreadableFiles());
            assertEquals(1, warnings.size(), label + " " + warnings);
            assertEquals("config: " + file + ": " + c[2] + " must be a section ({ ... }), using defaults",
                    warnings.get(0), label);
            if (mainBroken) {
                assertEquals(30, s.moduleSettings("crash_detective", CrashSettings.class).freezeSeconds(), label);
            } else {
                assertEquals("Survival", s.serverName(), label);
            }
            assertEquals(DiscordMessage.DEFAULT, s.discordMessages().get(AlertEvent.TEST), label);
            assertEquals(DiscordMessage.DEFAULT, s.discordMessages().get(AlertEvent.CRASH), label);
            assertEquals(2, s.fallbackOpLevel(), label);
            assertTrue(s.channels().get(Channel.DISCORD).enabled(), label);
            assertEquals(Map.of("lag_detective", true, "crash_detective", true), s.moduleEnabled(), label);
            // the owner's value stays in the file; loading again gives the same single warning
            warnings.clear();
            assertEquals(s, load());
            assertEquals(1, warnings.size(), label + " " + warnings);
        }
    }

    @Test
    void anyExceptionWhileReadingAFileOnlyAffectsThatFile() throws IOException {
        Map<String, ModuleSettingsParser<?>> m = new LinkedHashMap<>(modules());
        m.put("bad\u0000id", rd -> "never");
        write("config.json", "{ \"permissions\": { \"fallbackOpLevel\": 3 } }");
        write("crash-detective.json", "{ \"freezeSeconds\": 30 }");
        SettingsLoader.Result r = SettingsLoader.tryLoad(folder(), m, Optional.empty(), warnings::add);
        assertEquals(3, r.settings().fallbackOpLevel());
        assertEquals(30, r.settings().moduleSettings("crash_detective", CrashSettings.class).freezeSeconds());
        assertEquals(1, r.unreadableFiles().size(), r.unreadableFiles().toString());
        assertEquals(1, warnings.size(), warnings.toString());
        assertTrue(warnings.get(0).contains("bad"), warnings.get(0));
    }

    @Test
    void repairReplacesValueWhereSectionExpected() {
        CommentedConfig main = Jsonc.ordered();
        main.set(List.of("alerts"), "x");
        main.set(List.of("modules"), 5);
        CommentedConfig crash = Jsonc.ordered();
        crash.set(List.of("discordMessages"), "x");
        Map<String, CommentedConfig> trees = new LinkedHashMap<>();
        trees.put("lag_detective", Jsonc.ordered());
        trees.put("crash_detective", crash);
        SmtSettings s = SettingsLoader.readTrees(main, trees, modules(), true, warnings::add);
        assertEquals(Severity.WARNING, s.channels().get(Channel.DISCORD).minSeverity());
        assertTrue(main.contains(List.of("alerts", "discord", "webhooks")));
        assertEquals(Boolean.TRUE, main.get(List.of("modules", "lag_detective", "enabled")));
        assertEquals(Boolean.TRUE, crash.get(List.of("discordMessages", "crash", "enabled")));
        assertEquals(3, warnings.size(), warnings.toString());
        assertTrue(warnings.get(0).equals("config: config.json: alerts must be a section ({ ... }), using defaults"),
                warnings.get(0));
    }

    @Test
    void fileNameReplacesUnderscores() {
        assertEquals("crash-detective.json", SettingsLoader.fileName("crash_detective"));
        assertEquals("x.json", SettingsLoader.fileName("x"));
    }

    @Test
    void readTreesFillsGivenTreesAndRepairs() {
        CommentedConfig main = Jsonc.ordered();
        main.set(List.of("permissions", "fallbackOpLevel"), 9);
        CommentedConfig crash = Jsonc.ordered();
        crash.set(List.of("freezeSeconds"), 1);
        Map<String, CommentedConfig> trees = new LinkedHashMap<>();
        trees.put("lag_detective", Jsonc.ordered());
        trees.put("crash_detective", crash);
        SmtSettings s = SettingsLoader.readTrees(main, trees, modules(), true, warnings::add);
        assertEquals(2, s.fallbackOpLevel());
        assertEquals(2, ((Number) main.get(List.of("permissions", "fallbackOpLevel"))).intValue());
        assertEquals(15, ((Number) crash.get(List.of("freezeSeconds"))).intValue());
        assertEquals(CrashSettings.DEFAULTS, s.moduleSettings("crash_detective", CrashSettings.class));
        assertTrue(main.contains(List.of("alerts", "discord", "webhooks")));
        assertTrue(trees.get("lag_detective").contains(List.of("discordMessages", "lagTrend", "enabled")));
        assertEquals(2, warnings.size(), warnings.toString());
    }

    @Test
    void statusCardHeadersSayWhichFilesHoldLinks() throws IOException {
        load();
        assertTrue(read("config.json").contains("The tool files hold no links"), read("config.json"));
        Map<String, ModuleSettingsParser<?>> m = Map.of("status_card",
                new servermultitool.core.statuscard.CardSettingsParser());
        SettingsLoader.tryLoad(folder().resolve("card"), m, Optional.empty(), warnings::add);
        String main = read("card/config.json");
        assertTrue(main.contains("status-card.json, so do not share"), main);
        assertFalse(main.contains("The tool files hold no links"), main);
        String card = read("card/status-card.json");
        assertTrue(card.contains("DO NOT SHARE THIS FILE"), card);
        assertFalse(card.contains("safe to share"), card);
        assertTrue(warnings.isEmpty(), warnings.toString());
    }
}
