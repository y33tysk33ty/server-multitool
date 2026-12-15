package servermultitool.core.blocklog;

import java.util.List;
import servermultitool.core.config.SectionReader;

/** Block Log settings, read from the root of {@code block-log.json}. */
public record BlockLogSettings(
        int retentionDays,
        boolean logBlocks,
        boolean logKills,
        boolean logCommands,
        boolean logExplosions,
        boolean logContainers,
        List<String> privateCommands,
        List<String> alwaysLogKilledEntities,
        List<String> ignoredWorlds,
        int defaultSearchDays,
        int defaultSearchRadius,
        boolean saveContents,
        int contentsMaxMB,
        int contentsMaxKBPerBlock,
        int rollbackMaxRecords,
        int rollbackMillisPerTick) {

    public BlockLogSettings {
        privateCommands = List.copyOf(privateCommands);
        alwaysLogKilledEntities = List.copyOf(alwaysLogKilledEntities);
        ignoredWorlds = ignoredWorlds.stream().map(SearchParser::withNamespace).toList();
    }

    public static final BlockLogSettings DEFAULTS = new BlockLogSettings(14, true, true, true, true, true,
            List.of("msg", "tell", "w", "whisper", "teammsg", "tm", "r", "reply", "pm", "dm", "mail",
                    "login", "l", "register", "reg", "changepassword", "password"),
            List.of(), List.of(), 3, 10, true, 500, 256, 200_000, 2);

    /** {@link #contentsMaxMB} in bytes. */
    public long contentsMaxBytes() {
        return contentsMaxMB * 1024L * 1024L;
    }

    public static BlockLogSettings read(SectionReader r) {
        BlockLogSettings d = DEFAULTS;
        int retention = r.intKey("retentionDays", d.retentionDays, 1, 3650, "1-3650",
                "Days records are kept. Older records are deleted in the background.");
        boolean blocks = r.boolKey("logBlocks", d.logBlocks,
                "Record blocks placed and broken by players and machines (including buckets and fire lit by"
                        + " players), and explosions.");
        boolean kills = r.boolKey("logKills", d.logKills,
                "Record kills (players killed, and the animals and villagers players kill).");
        boolean commands = r.boolKey("logCommands", d.logCommands,
                "Record the commands players type.");
        boolean explosions = r.boolKey("logExplosions", d.logExplosions,
                "Record the blocks destroyed by explosions, and what set them off.");
        boolean containers = r.boolKey("logContainers", d.logContainers,
                "Record items players put into and take out of chests, barrels and other containers.");
        List<String> priv = r.stringListKey("privateCommands", d.privateCommands,
                "Commands whose text is kept private. For these, only the command's name is saved, never what\n"
                        + "follows it (so messages and passwords are not stored). Write the names without the /.\n"
                        + "Example: [\"msg\", \"login\"]");
        List<String> always = r.stringListKey("alwaysLogKilledEntities", d.alwaysLogKilledEntities,
                "Extra mobs whose killing by a player is recorded, as entity ids or tags (a tag starts with #).\n"
                        + "Example: [\"minecraft:cow\", \"#minecraft:raiders\"]");
        List<String> ignored = r.stringListKey("ignoredWorlds", d.ignoredWorlds,
                "Dimensions that are not recorded at all, as dimension ids, for example a resource world.\n"
                        + "Example: [\"minecraft:the_nether\"]");
        int days = r.intKey("defaultSearchDays", d.defaultSearchDays, 1, 3650, "1-3650",
                "How many days back a search looks when the command has no time: filter.");
        int radius = r.intKey("defaultSearchRadius", d.defaultSearchRadius, 1, 100, "1-100",
                "How many blocks around the player a search covers when the command has no radius: filter.\n"
                        + "A search with a player: filter and no radius: or at: covers all worlds.");
        boolean saveContents = r.boolKey("saveContents", d.saveContents,
                "Save what was inside broken or blown-up blocks (chests, barrels, signs, machines) and the full\n"
                        + "details of items taken from or put into containers (enchantments, names), so a rollback can\n"
                        + "put them back. Not saved when the player placed that block themselves. Explosions always\n"
                        + "save. Turn off to save none (rollbacks then restore blocks without their contents).");
        int contentsMax = r.intKey("contentsMaxMB", d.contentsMaxMB, 1, 1_000_000, "1-1000000",
                "Most space, in MB, that saved contents, item details and undo data may use together. When it\n"
                        + "is reached, the oldest saved contents are dropped first; their records still roll back\n"
                        + "blocks, just without contents. Undo data is never dropped.");
        int perBlock = r.intKey("contentsMaxKBPerBlock", d.contentsMaxKBPerBlock, 1, 16_384, "1-16384",
                "Most space, in KB (compressed), the contents of one block may use. A bigger block is still\n"
                        + "recorded, but without its contents.");
        int maxRecords = r.intKey("rollbackMaxRecords", d.rollbackMaxRecords, 1, 10_000_000, "1-10000000",
                "Most records one rollback may change. A rollback that matches more is refused; narrow it with\n"
                        + "a shorter time: or a smaller radius:.");
        int millisPerTick = r.intKey("rollbackMillisPerTick", d.rollbackMillisPerTick, 1, 50, "1-50",
                "Milliseconds of each server tick (50 ms) a running rollback may use. Higher is faster but can\n"
                        + "lag the server.");
        return new BlockLogSettings(retention, blocks, kills, commands, explosions, containers, priv, always,
                ignored, days, radius, saveContents, contentsMax, perBlock, maxRecords, millisPerTick);
    }
}
