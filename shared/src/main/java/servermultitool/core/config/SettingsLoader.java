package servermultitool.core.config;

import com.electronwill.nightconfig.core.CommentedConfig;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;
import servermultitool.core.alert.AlertEvent;
import servermultitool.core.alert.Channel;
import servermultitool.core.alert.ChannelSettings;
import servermultitool.core.alert.DiscordMessage;
import servermultitool.core.alert.DiscordMessages;
import servermultitool.core.alert.DiscordRouter;
import servermultitool.core.alert.DiscordWebhookSink;
import servermultitool.core.alert.Severity;
import servermultitool.core.module.ModuleSettingsParser;

/**
 * Reads the config folder ({@code config/servermultitool/}): {@code config.json} with the shared settings and one
 * file per module ({@link #fileName}). Missing files and keys are added with their comments and saved; invalid values
 * are reported (naming the file and key), replaced by the default in memory only and left in the file. A file that
 * cannot be read is never rewritten: its part of the settings comes from the previous settings, or the defaults.
 * Webhook links never appear in a warning.
 */
public final class SettingsLoader {
    static final String MAIN_FILE = "config.json";
    static final String WEBHOOKS = "alerts.discord.webhooks";
    private static final String CORE = "core";

    private SettingsLoader() {
    }

    /** The loaded settings and the names of the files that could not be read (in load order). */
    public record Result(SmtSettings settings, List<String> unreadableFiles) {
        public Result {
            unreadableFiles = List.copyOf(unreadableFiles);
        }
    }

    /** What {@link #load} did: the settings, and how the move of the 0.0.3 settings went. */
    public record Load(Result result, LegacyMigration.Outcome migration) {
    }

    /**
     * Start and {@code /smt reload}: moves the 0.0.3 settings first (at start, or while the config folder does not
     * exist yet), then loads the config folder in {@code configDir}. When the move fails, nothing is created or
     * saved, so the next start tries again: the settings are the {@code previous} ones (reload) or the defaults, in
     * memory only.
     */
    public static Load load(Path configDir, Map<String, ModuleSettingsParser<?>> modules,
                            Optional<SmtSettings> previous, Consumer<String> warn) {
        return load(configDir, modules, previous, warn, () -> { });
    }

    /** Test hook: {@code beforeMove} as in {@link LegacyMigration#run(Path, Map, Consumer, Runnable)}. */
    static Load load(Path configDir, Map<String, ModuleSettingsParser<?>> modules, Optional<SmtSettings> previous,
                     Consumer<String> warn, Runnable beforeMove) {
        Path folder = configDir.resolve(LegacyMigration.NEW_FOLDER);
        LegacyMigration.Outcome outcome = previous.isEmpty() || !Files.exists(folder)
                ? LegacyMigration.run(configDir, modules, warn, beforeMove)
                : LegacyMigration.Outcome.NOTHING_TO_DO;
        if (outcome == LegacyMigration.Outcome.FAILED) {
            SmtSettings inMemory = previous.orElseGet(() -> defaults(modules));
            return new Load(new Result(inMemory, List.of()), outcome);
        }
        return new Load(tryLoad(folder, modules, previous, warn), outcome);
    }

    /** Every setting at its default, without touching any file. */
    static SmtSettings defaults(Map<String, ModuleSettingsParser<?>> modules) {
        Map<String, ModulePart> parts = new LinkedHashMap<>();
        for (Map.Entry<String, ModuleSettingsParser<?>> e : modules.entrySet()) {
            parts.put(e.getKey(), defaultModule(e.getKey(), e.getValue()));
        }
        return combine(defaultMain(modules.keySet()), parts);
    }

    /** The file of a module: its id with {@code _} replaced by {@code -}, plus {@code .json}. */
    public static String fileName(String moduleId) {
        return moduleId.replace('_', '-') + ".json";
    }

    /**
     * Loads every file in {@code folder} (created when missing). Module ids are the keys of {@code modules}, in order;
     * a non-null parser reads that module's settings from the root of its file, and one that throws gives that
     * module's defaults and one warning. An unreadable file takes its part from {@code previous} (on reload), or the
     * defaults (at startup), and is listed in {@link Result#unreadableFiles()}.
     */
    public static Result tryLoad(Path folder, Map<String, ModuleSettingsParser<?>> modules,
                                 Optional<SmtSettings> previous, Consumer<String> warn) {
        Set<String> ids = modules.keySet();
        boolean canSave = true;
        try {
            Files.createDirectories(folder);
        } catch (IOException e) {
            warn.accept("config: could not create the config folder (" + e.getClass().getSimpleName()
                    + "); using the settings in memory only");
            canSave = false;
        }
        List<String> unreadable = new ArrayList<>();

        MainPart main = null;
        try {
            Path mainPath = folder.resolve(MAIN_FILE);
            ConfigFile.Loaded loaded = ConfigFile.load(mainPath, warn);
            if (loaded.readable()) {
                SectionReader r = new SectionReader(loaded.config(), "", fileWarn(MAIN_FILE, warn));
                MainPart read = readMain(r, ids);
                ConfigFile.warnUnknownKeys(loaded.config(), r.readPaths(), Set.of(WEBHOOKS), MAIN_FILE, warn);
                main = read;
                if (canSave && r.changed()) {
                    save(mainPath, loaded.config(), mainHeader(ids), warn);
                }
            }
        } catch (RuntimeException ex) {
            warnUnexpected(MAIN_FILE, ex, warn);
        }
        if (main == null) {
            unreadable.add(MAIN_FILE);
            main = previous.map(p -> MainPart.of(p, ids)).orElseGet(() -> defaultMain(ids));
        }

        Map<String, ModulePart> parts = new LinkedHashMap<>();
        for (Map.Entry<String, ModuleSettingsParser<?>> e : modules.entrySet()) {
            String id = e.getKey();
            String file = fileName(id);
            ModulePart part = null;
            try {
                Path path = folder.resolve(file);
                ConfigFile.Loaded m = ConfigFile.load(path, warn);
                if (m.readable()) {
                    SectionReader r = new SectionReader(m.config(), "", fileWarn(file, warn));
                    ModulePart read = readModule(id, e.getValue(), r);
                    if (read.complete()) {
                        ConfigFile.warnUnknownKeys(m.config(), r.readPaths(), Set.of(), file, warn);
                    }
                    part = read;
                    if (canSave && r.changed()) {
                        save(path, m.config(), moduleHeader(id), warn);
                    }
                }
            } catch (RuntimeException ex) {
                warnUnexpected(file, ex, warn);
            }
            if (part == null) {
                unreadable.add(file);
                part = previous.flatMap(p -> ModulePart.of(p, id)).orElseGet(() -> defaultModule(id, e.getValue()));
            }
            parts.put(id, part);
        }
        return new Result(combine(main, parts), unreadable);
    }

    /** The safety net: an unexpected error while reading one file makes only that file count as unreadable. */
    private static void warnUnexpected(String file, RuntimeException ex, Consumer<String> warn) {
        // never the message: it could quote a value from the file
        warn.accept("config: " + file + " could not be read (" + ex.getClass().getSimpleName()
                + "); using its previous settings (or the defaults), the file was not changed");
    }

    /**
     * Reads already-parsed trees: {@code main} is config.json, {@code moduleTrees} holds one tree per key of
     * {@code parsers} (the module's file). Missing keys and comments are added to the given trees; with
     * {@code repairing} an invalid value is also replaced by its default in the tree. The caller saves the trees
     * (see {@link #mainHeader}, {@link #moduleHeader}, {@link #fileName}). Used by the 0.0.3 migration.
     */
    static SmtSettings readTrees(CommentedConfig main, Map<String, CommentedConfig> moduleTrees,
                                 Map<String, ModuleSettingsParser<?>> parsers, boolean repairing,
                                 Consumer<String> warn) {
        Set<String> ids = parsers.keySet();
        SectionReader mainReader = new SectionReader(main, "", fileWarn(MAIN_FILE, warn));
        MainPart mainPart = readMain(repairing ? mainReader.repairing() : mainReader, ids);
        Map<String, ModulePart> parts = new LinkedHashMap<>();
        for (Map.Entry<String, ModuleSettingsParser<?>> e : parsers.entrySet()) {
            CommentedConfig tree = moduleTrees.get(e.getKey());
            if (tree == null) {
                throw new IllegalArgumentException("no tree for module " + e.getKey());
            }
            SectionReader r = new SectionReader(tree, "", fileWarn(fileName(e.getKey()), warn));
            parts.put(e.getKey(), readModule(e.getKey(), e.getValue(), repairing ? r.repairing() : r));
        }
        return combine(mainPart, parts);
    }

    private static void save(Path path, CommentedConfig config, String header, Consumer<String> warn) {
        try {
            ConfigFile.save(path, config, header);
        } catch (IOException | RuntimeException e) {
            warn.accept("config: could not save " + path.getFileName() + " (" + e.getClass().getSimpleName() + ")");
        }
    }

    /** Puts the file name into the reader's {@code config: <key> ...} warnings. */
    private static Consumer<String> fileWarn(String file, Consumer<String> warn) {
        return m -> warn.accept(m.startsWith("config: ") ? "config: " + file + ": " + m.substring(8) : m);
    }

    // ---------------------------------------------------------------- headers

    static String mainHeader(Set<String> moduleIds) {
        List<String> files = new ArrayList<>();
        for (String id : moduleIds) {
            files.add(fileName(id));
        }
        return "Server MultiTool: main settings\n"
                + "\n"
                + "This file holds the settings every tool shares: who may use the commands, where alerts go\n"
                + "(chat, Discord, the alerts.log file), your Discord webhooks, player activity, reports, and\n"
                + "which tools are turned on.\n"
                + (files.isEmpty() ? "" : "Each tool has its own file in this folder for its settings and its Discord\n"
                        + "messages: " + String.join(", ", files) + ".\n")
                + "\n"
                + "Webhook links are secret: anyone who has one can post in your Discord channel. They live only\n"
                + (moduleIds.contains(STATUS_CARD)
                        ? "in this file and in " + fileName(STATUS_CARD) + ", so do not share those two. The other tool files\n"
                                + "hold no links and are safe to share.\n"
                        : "in this file, so do not share it. The tool files hold no links and are safe to share.\n")
                + "\n"
                + "Run /smt reload to apply changes without a restart (turning a tool on or off needs a restart).\n"
                + "Comments you add may be lost when the mod adds new settings.";
    }

    /** The only tool whose own file holds a webhook link. */
    private static final String STATUS_CARD = "status_card";

    static String moduleHeader(String moduleId) {
        String about = switch (moduleId) {
            case "lag_detective" -> "Lag Detective watches how long each server tick takes. When the server gets\n"
                    + "slow it finds the cause (a mod, a chunk, a machine or a crowd of mobs), alerts staff and\n"
                    + "suggests fixes they can apply with a click.\n";
            case "crash_detective" -> "Crash Detective explains crashes and freezes. It notes what the server was doing,\n"
                    + "names the mod most likely to blame and alerts staff, also about problems from the last run\n"
                    + "when the server starts again.\n";
            case "block_log" -> "Block Log keeps a record of what players do to the world: blocks placed and broken,\n"
                    + "kills, commands, explosions and items moved in and out of containers. Staff look it up with\n"
                    + "/smt blocklog. It changes the world only when staff confirm a rollback (or an undo of\n"
                    + "one) with /smt blocklog rollback. Records are kept for\n"
                    + "retentionDays days in servermultitool/blocklog/blocklog.db.\n";
            case "playtime" -> "Playtime counts the active time (not AFK) of every player, gives ranks at set times and\n"
                    + "can pay a salary. Players see theirs with /activetime. It works with FTB Ranks, LuckPerms, or\n"
                    + "any rank mod that has a command. Times are kept in servermultitool/playtime/players.json.\n";
            case STATUS_CARD -> "Status Card keeps one Discord message up to date with how the server is doing. The whole\n"
                    + "look of the card is in this file: change it, run /smt reload, and the card changes.\n"
                    + "\n"
                    + "What you can use in the texts below (capitals do not matter):\n"
                    + "  Server       {server} {address} {motd} {loader} {minecraft} {mods}\n"
                    + "  Players      {online_players} = 3/20   {player_count} = 3   {max_players} = 20\n"
                    + "               {player_names} = Alex, Steve\n"
                    + "  Performance  {tps} = 20   {mspt} = 5.2 ms   {memory_used} = 4.1 GB   {memory_max} = 10 GB\n"
                    + "  Time         {uptime} = 2 h 5 min   {started} = 2 hours ago   {stopped} = 5 minutes ago\n"
                    + "  World        {world_day} = 152   {weather} = Rain\n"
                    + "  Today        {chat_today} = 12 chat messages   {players_today} = 4 players\n"
                    + "               {peak_today} = 3   {chat_today_number} = 12   {players_today_number} = 4\n"
                    + "A line or box is left out while everything it would fill in is empty, such as {uptime} when\n"
                    + "the server is offline.\n";
            default -> "";
        };
        String contents = moduleId.equals(STATUS_CARD)
                ? "This file holds a webhook link, which is secret: DO NOT SHARE THIS FILE. Turn the tool on or\n"
                        + "off under modules in config.json.\n"
                : AlertEvent.forModule(moduleId).isEmpty()
                ? "This file holds this tool's settings. It holds no webhook links, so it is safe to share when\n"
                        + "asking for help. Turn the tool on or off under modules in config.json.\n"
                : "This file holds this tool's settings, then its Discord messages (discordMessages, one block\n"
                        + "per alert; leave a part empty to keep the built-in wording). It holds no webhook links, so it\n"
                        + "is safe to share when asking for help. Turn the tool on or off under modules in config.json.\n";
        return "Server MultiTool: " + displayName(moduleId) + " settings\n"
                + "\n"
                + about
                + (about.isEmpty() ? "" : "\n")
                + contents
                + "\n"
                + "Run /smt reload to apply changes without a restart.\n"
                + "Comments you add may be lost when the mod adds new settings.";
    }

    /** {@code lag_detective} becomes {@code Lag Detective}. */
    private static String displayName(String moduleId) {
        StringBuilder sb = new StringBuilder();
        for (String word : moduleId.split("_")) {
            if (word.isEmpty()) {
                continue;
            }
            if (sb.length() > 0) {
                sb.append(' ');
            }
            sb.append(Character.toUpperCase(word.charAt(0))).append(word.substring(1));
        }
        return sb.toString();
    }

    // ---------------------------------------------------------------- main file

    /** The modules a new server runs; every other one stays off until the owner turns it on. */
    private static final Set<String> ON_BY_DEFAULT = Set.of("lag_detective", "crash_detective");

    /** Whether a module is on in a new config (or when config.json does not mention it yet). */
    public static boolean enabledByDefault(String moduleId) {
        return ON_BY_DEFAULT.contains(moduleId);
    }

    /** Everything config.json holds. */
    private record MainPart(int opLevel, Duration cooldown, Map<Channel, ChannelSettings> channels, String server,
                            Map<String, String> webhooks, String defaultWebhook, Duration window, int maxEntries,
                            int sample, int radius, int maxCount, Duration maxAge, Map<String, Boolean> moduleEnabled,
                            Map<AlertEvent, DiscordMessage> messages) {
        static MainPart of(SmtSettings p, Set<String> ids) {
            Map<String, Boolean> enabled = new LinkedHashMap<>();
            for (String id : ids) {
                enabled.put(id, p.moduleEnabled().getOrDefault(id, enabledByDefault(id)));
            }
            return new MainPart(p.fallbackOpLevel(), p.dedupeCooldown(), p.channels(), p.serverName(), p.webhooks(),
                    p.defaultWebhook(), p.activityWindow(), p.activityMaxEntries(), p.positionSampleTicks(),
                    p.areaRadiusBlocks(), p.reportsMaxCount(), p.reportsMaxAge(), enabled,
                    messagesOf(p, AlertEvent.forModule(CORE)));
        }
    }

    private static MainPart defaultMain(Set<String> ids) {
        return readMain(new SectionReader(Jsonc.ordered(), "", m -> { }), ids);
    }

    private static MainPart readMain(SectionReader r, Set<String> moduleIds) {
        String server = r.stringKey("server", "",
                "A short name for this server, used by {server} in Discord messages.\n"
                        + "Allowed: any short text.");
        int opLevel = r.intKey("permissions.fallbackOpLevel", 2, 0, 4, "0-4",
                "The op level a player needs for Server MultiTool commands when no permissions mod (such as\n"
                        + "LuckPerms) answers. 2 = the usual level for moderators.");
        long cooldown = r.longKey("alerts.dedupeCooldownSeconds", 300, 0, Long.MAX_VALUE / 1000, "0 or more",
                "Seconds during which the same alert is not sent again. 0 sends every repeat.");
        Map<Channel, ChannelSettings> channels = new EnumMap<>(Channel.class);
        channels.put(Channel.IN_GAME, channel(r.section("alerts.inGame"), true, Severity.WARNING,
                "Show alerts in chat to online staff."));
        channels.put(Channel.DISCORD, channel(r.section("alerts.discord"), true, Severity.WARNING,
                "Send alerts to Discord. Nothing is sent until you add a webhook under webhooks below\n"
                        + "(and name it in defaultWebhook)."));
        SectionReader discord = r.section("alerts.discord");
        Map<String, String> webhooks = webhooks(discord);
        String defaultWebhook = discord.stringKey("defaultWebhook", "",
                "The webhook (a name from webhooks above, not a link) that gets the Discord alerts, unless a\n"
                        + "message in a tool's file names its own.\n"
                        + "Example: \"staff\"\n"
                        + "Empty = no default: only messages that name their own webhook are sent.\n"
                        + "Allowed: a webhook name from webhooks above, or \"\" for none.");
        channels.put(Channel.LOG, channel(r.section("alerts.log"), true, Severity.INFO,
                "Write alerts to the alerts.log file (in the servermultitool/logs folder)."));
        long window = r.longKey("activity.windowSeconds", 300, 30, 3600, "30-3600",
                "How long player actions are remembered, in seconds. Used to show who was doing what near a\n"
                        + "lag spot or a crash.");
        int maxEntries = r.intKey("activity.maxEntries", 20000, 1000, 200000, "1000-200000",
                "The most player actions kept in memory. The oldest are dropped first.");
        int sample = r.intKey("activity.positionSampleTicks", 100, 20, 1200, "20-1200",
                "How often player positions are noted, in ticks (20 ticks = 1 second).");
        int radius = r.intKey("activity.areaRadiusBlocks", 48, 16, 512, "16-512",
                "The radius in blocks used for \"who was nearby\".");
        int maxCount = r.intKey("reports.maxCount", 200, 1, 10000, "1-10000",
                "The most reports kept (in the servermultitool/reports folder). The oldest are deleted first.");
        long maxAgeDays = r.longKey("reports.maxAgeDays", 30, 1, 3650, "1-3650",
                "Reports older than this many days are deleted.");
        Map<String, Boolean> modules = new LinkedHashMap<>();
        for (String id : moduleIds) {
            modules.put(id, r.section("modules." + id).boolKey("enabled", enabledByDefault(id),
                    "Turn " + displayName(id) + " on or off. Its own settings are in " + fileName(id) + ".\n"
                            + "Changing this needs a server restart."));
            r.sectionHelp("modules." + id, displayName(id) + (AlertEvent.forModule(id).isEmpty()
                    ? " (its settings are in " : " (its settings and Discord messages are in ") + fileName(id) + ").");
        }
        Map<AlertEvent, DiscordMessage> messages = DiscordMessages.read(r, AlertEvent.forModule(CORE));
        return new MainPart(opLevel, Duration.ofSeconds(cooldown), channels, server, webhooks, defaultWebhook,
                Duration.ofSeconds(window), maxEntries, sample, radius, maxCount, Duration.ofDays(maxAgeDays), modules,
                messages);
    }

    private static Map<String, String> webhooks(SectionReader discord) {
        Map<String, Object> raw = discord.objectKey("webhooks",
                "Your Discord webhooks, each with a short name you choose and its link.\n"
                        + "To get a link: in Discord open the channel settings > Integrations > Webhooks > New Webhook >\n"
                        + "Copy Webhook URL.\n"
                        + "Example: \"webhooks\": { \"staff\": \"https://discord.com/api/webhooks/123/abc\","
                        + " \"logs\": \"https://discord.com/api/webhooks/456/def\" }\n"
                        + "Keep these links secret: anyone who has one can post in your channel.\n"
                        + "Allowed: names you choose, each with a webhook link. Default: {} (no webhooks).");
        Map<String, String> out = new LinkedHashMap<>();
        for (Map.Entry<String, Object> e : raw.entrySet()) {
            if (e.getValue() instanceof String s) {
                out.put(e.getKey(), s); // a link-shaped name is checked (without echoing it) by DiscordRouter
            } else if (DiscordWebhookSink.looksLikeLink(e.getKey())) {
                discord.warn("config: " + WEBHOOKS + ": " + DiscordRouter.LINK_AS_NAME);
            } else {
                discord.warnKey("webhooks." + e.getKey(), "must be text (the webhook link), ignored");
            }
        }
        return out;
    }

    private static ChannelSettings channel(SectionReader s, boolean defEnabled, Severity defMin, String enabledHelp) {
        boolean enabled = s.boolKey("enabled", defEnabled, enabledHelp);
        Severity min = severityKey(s, "minSeverity", defMin);
        Map<String, Severity> overrides = overridesKey(s, "moduleOverrides");
        return new ChannelSettings(enabled, min, overrides);
    }

    private static Severity severityKey(SectionReader s, String key, Severity def) {
        Object v = s.rawWithHelp(key, def.name(),
                "The least serious alert sent here: INFO (everything), WARNING, or CRITICAL (only the worst).\n"
                        + "Allowed: INFO, WARNING or CRITICAL. Default: " + def.name() + ".");
        if (v == null) {
            return def;
        }
        if (v instanceof String str) {
            Optional<Severity> parsed = Severity.parse(str);
            if (parsed.isPresent()) {
                return parsed.get();
            }
        }
        s.warnKey(key, "must be INFO, WARNING or CRITICAL, using default " + def);
        s.repairTo(key, def.name());
        return def;
    }

    private static Map<String, Severity> overridesKey(SectionReader s, String key) {
        Object v = s.rawWithHelp(key, new ArrayList<String>(),
                "A different minimum for one tool here, as \"tool=SEVERITY\" entries. Tools that send alerts:\n"
                        + "lag_detective, crash_detective.\n"
                        + "Example: [\"lag_detective=CRITICAL\"]\n"
                        + "Allowed: a list of \"tool=SEVERITY\" entries. Default: [].");
        Map<String, Severity> out = new LinkedHashMap<>();
        if (v == null) {
            return out;
        }
        if (!(v instanceof List<?> list)) {
            s.warnKey(key, "must be a list of \"module=SEVERITY\" entries, using default []");
            s.repairTo(key, new ArrayList<String>());
            return out;
        }
        List<Object> kept = new ArrayList<>();
        for (Object o : list) {
            int eq = o instanceof String str ? str.indexOf('=') : -1;
            if (eq > 0) {
                String module = ((String) o).substring(0, eq).trim();
                Optional<Severity> sev = Severity.parse(((String) o).substring(eq + 1));
                if (!module.isEmpty() && sev.isPresent()) {
                    out.put(module, sev.get());
                    kept.add(o);
                    continue;
                }
            }
            String shown = !(o instanceof String str) ? "(not text)"
                    : str.contains("/") ? "(looks like a link)" : "\"" + str + "\"";
            s.warnKey(key, "entry " + shown
                    + " ignored, expected \"module=SEVERITY\"");
        }
        if (kept.size() != list.size()) {
            s.repairTo(key, kept);
        }
        return out;
    }

    // ---------------------------------------------------------------- module files

    /** A module file's part: its settings (null when it has no parser) and its Discord messages. */
    private record ModulePart(Object settings, Map<AlertEvent, DiscordMessage> messages, boolean complete) {
        static Optional<ModulePart> of(SmtSettings p, String id) {
            if (!p.moduleSettings().containsKey(id) && !p.moduleEnabled().containsKey(id)) {
                return Optional.empty();
            }
            return Optional.of(new ModulePart(p.moduleSettings().get(id), messagesOf(p, AlertEvent.forModule(id)),
                    true));
        }
    }

    private static ModulePart defaultModule(String id, ModuleSettingsParser<?> parser) {
        return readModule(id, parser, new SectionReader(Jsonc.ordered(), "", m -> { }));
    }

    private static ModulePart readModule(String id, ModuleSettingsParser<?> parser, SectionReader r) {
        Object settings = null;
        boolean complete = true;
        if (parser != null) {
            try {
                settings = parser.read(r);
            } catch (RuntimeException e) {
                complete = false;
                // the reader's warn names the file
                r.warn("config: the settings could not be read (" + e.getClass().getSimpleName()
                        + "), using the module's defaults");
                try {
                    settings = parser.read(new SectionReader(Jsonc.ordered(), "", m -> { }));
                } catch (RuntimeException e2) {
                    r.warn("config: the module has no usable defaults; it gets no settings");
                }
            }
        }
        List<AlertEvent> events = AlertEvent.forModule(id);
        // a tool without alerts has no discordMessages section at all
        Map<AlertEvent, DiscordMessage> messages = events.isEmpty() ? Map.of() : DiscordMessages.read(r, events);
        return new ModulePart(settings, messages, complete);
    }

    private static Map<AlertEvent, DiscordMessage> messagesOf(SmtSettings p, List<AlertEvent> events) {
        Map<AlertEvent, DiscordMessage> out = new LinkedHashMap<>();
        for (AlertEvent e : events) {
            out.put(e, p.discordMessages().getOrDefault(e, DiscordMessage.DEFAULT));
        }
        return out;
    }

    private static SmtSettings combine(MainPart m, Map<String, ModulePart> parts) {
        Map<String, Object> moduleSettings = new LinkedHashMap<>();
        Map<AlertEvent, DiscordMessage> messages = new EnumMap<>(AlertEvent.class);
        messages.putAll(m.messages());
        for (Map.Entry<String, ModulePart> e : parts.entrySet()) {
            if (e.getValue().settings() != null) {
                moduleSettings.put(e.getKey(), e.getValue().settings());
            }
            messages.putAll(e.getValue().messages());
        }
        return new SmtSettings(m.opLevel(), m.cooldown(), m.channels(), m.server(), m.webhooks(), m.defaultWebhook(),
                m.window(), m.maxEntries(), m.sample(), m.radius(), m.maxCount(), m.maxAge(), m.moduleEnabled(),
                moduleSettings, messages);
    }
}
