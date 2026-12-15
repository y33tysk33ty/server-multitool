package servermultitool.core.config;

import com.electronwill.nightconfig.core.CommentedConfig;
import com.electronwill.nightconfig.core.Config;
import com.electronwill.nightconfig.core.UnmodifiableConfig;
import com.electronwill.nightconfig.core.file.CommentedFileConfig;
import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import servermultitool.core.alert.DiscordWebhookSink;
import servermultitool.core.module.ModuleSettingsParser;
import servermultitool.core.text.Texts;

/**
 * Moves the settings of 0.0.3 ({@code config/servermultitool.toml}) into the config folder
 * ({@code config/servermultitool/}) on the first start with 0.0.4. The old file is renamed to
 * {@code servermultitool.toml.old}, never deleted. The new files are written to a temporary folder first and moved
 * into place in one step, so a crash half way leaves the old file untouched and the next start migrates again.
 * No warning or exception message ever contains the webhook link.
 */
public final class LegacyMigration {
    public enum Outcome { NOTHING_TO_DO, MIGRATED, SKIPPED_FOLDER_EXISTS, FAILED }

    static final String OLD_FILE = "servermultitool.toml";
    static final String OLD_RENAMED = "servermultitool.toml.old";
    static final String NEW_FOLDER = "servermultitool";
    static final String TEMP_FOLDER = "servermultitool.migrating";
    private static final String WEBHOOK_URL = "alerts.discord.webhookUrl";
    private static final String MODULES = "modules";
    private static final String ENABLED = "enabled";
    private static final String MIGRATED_WEBHOOK = "main";

    private LegacyMigration() {
    }

    public static Outcome run(Path configDir, Map<String, ModuleSettingsParser<?>> modules, Consumer<String> warn) {
        return run(configDir, modules, warn, () -> { });
    }

    /**
     * Test-only hook: {@code beforeMove} runs after the temporary folder is written and before it is moved into
     * place, so a test can simulate a crash there by throwing.
     */
    static Outcome run(Path configDir, Map<String, ModuleSettingsParser<?>> modules, Consumer<String> warn,
                       Runnable beforeMove) {
        Path oldFile = configDir.resolve(OLD_FILE);
        Path folder = configDir.resolve(NEW_FOLDER);
        if (!Files.isRegularFile(oldFile)) {
            return Outcome.NOTHING_TO_DO;
        }
        if (Files.exists(folder)) {
            warn.accept(Texts.loadDefault().get("config.oldFileIgnored"));
            return Outcome.SKIPPED_FOLDER_EXISTS;
        }
        Path temp = configDir.resolve(TEMP_FOLDER);
        try {
            CommentedConfig old = readOld(oldFile);
            CommentedConfig main = Jsonc.ordered();
            Map<String, CommentedConfig> moduleTrees = new LinkedHashMap<>();
            for (String id : modules.keySet()) {
                moduleTrees.put(id, Jsonc.ordered());
            }
            split(old, main, moduleTrees, warn);
            SettingsLoader.readTrees(main, moduleTrees, modules, true, warn);

            deleteTree(temp);
            Files.createDirectories(temp);
            ConfigFile.save(temp.resolve(SettingsLoader.MAIN_FILE), main, SettingsLoader.mainHeader(modules.keySet()));
            for (Map.Entry<String, CommentedConfig> e : moduleTrees.entrySet()) {
                ConfigFile.save(temp.resolve(SettingsLoader.fileName(e.getKey())), e.getValue(),
                        SettingsLoader.moduleHeader(e.getKey()));
            }
            beforeMove.run();
            move(temp, folder);
        } catch (IOException | RuntimeException e) {
            // never the message: a parse error could quote the file, which holds the webhook link
            warn.accept("config: could not move the settings from " + OLD_FILE + " (" + e.getClass().getSimpleName()
                    + "); the old file was not changed. Server MultiTool runs with the default settings for now"
                    + " and tries the move again at the next start");
            deleteQuietly(temp);
            return Outcome.FAILED;
        }
        try {
            move(oldFile, configDir.resolve(OLD_RENAMED));
        } catch (IOException | RuntimeException e) {
            warn.accept("config: the settings were moved, but " + OLD_FILE + " could not be renamed to "
                    + OLD_RENAMED + " (" + e.getClass().getSimpleName() + ")");
        }
        return Outcome.MIGRATED;
    }

    private static CommentedConfig readOld(Path file) throws IOException {
        try (CommentedFileConfig c = CommentedFileConfig.builder(file).preserveInsertionOrder().build()) {
            c.load();
            return copy(c);
        }
    }

    /** Fills {@code main} and the module trees from the old tree (see the class comment for the layout). */
    private static void split(CommentedConfig old, CommentedConfig main, Map<String, CommentedConfig> moduleTrees,
                              Consumer<String> warn) {
        for (CommentedConfig.Entry e : old.entrySet()) {
            if (!e.getKey().equals(MODULES) || !(e.getValue() instanceof UnmodifiableConfig)) {
                main.set(List.of(e.getKey()), copyValue(e.getValue()));
            }
        }
        if (old.get(MODULES) instanceof UnmodifiableConfig modules) {
            CommentedConfig mainModules = Jsonc.ordered();
            for (UnmodifiableConfig.Entry m : modules.entrySet()) {
                String id = m.getKey();
                CommentedConfig tree = moduleTrees.get(id);
                if (tree == null || !(m.getValue() instanceof UnmodifiableConfig section)) {
                    mainModules.set(List.of(id), copyValue(m.getValue())); // unknown: kept, warned about on load
                    continue;
                }
                CommentedConfig enabledSection = Jsonc.ordered();
                for (UnmodifiableConfig.Entry s : section.entrySet()) {
                    if (s.getKey().equals(ENABLED)) {
                        enabledSection.set(List.of(ENABLED), copyValue(s.getValue()));
                    } else {
                        tree.set(List.of(s.getKey()), copyValue(s.getValue()));
                    }
                }
                mainModules.set(List.of(id), enabledSection);
            }
            main.set(List.of(MODULES), mainModules);
        }
        moveWebhook(main, warn);
    }

    /** The old single link becomes the webhook named {@code main}, if valid; the old key is always dropped. */
    private static void moveWebhook(CommentedConfig main, Consumer<String> warn) {
        List<String> path = List.of("alerts", "discord", "webhookUrl");
        if (!main.contains(path)) {
            return;
        }
        Object url = main.get(path);
        main.remove(path);
        if (url instanceof String s && !s.isBlank()) {
            if (DiscordWebhookSink.parseUrl(s).isPresent()) {
                CommentedConfig hooks = Jsonc.ordered();
                hooks.set(List.of(MIGRATED_WEBHOOK), s.trim());
                main.set(List.of("alerts", "discord", "webhooks"), hooks);
                main.set(List.of("alerts", "discord", "defaultWebhook"), MIGRATED_WEBHOOK);
                return;
            }
        }
        if (url instanceof String s && s.isBlank()) {
            return;
        }
        warn.accept("config: " + WEBHOOK_URL + " in " + OLD_FILE + " is not a valid webhook link; no webhook was"
                + " created. Add one under alerts.discord.webhooks in config.json.");
    }

    /** Deep copy into insertion-ordered trees (comments are not carried over; the new files get their own). */
    private static CommentedConfig copy(UnmodifiableConfig from) {
        CommentedConfig out = Jsonc.ordered();
        for (UnmodifiableConfig.Entry e : from.entrySet()) {
            out.set(List.of(e.getKey()), copyValue(e.getValue()));
        }
        return out;
    }

    private static Object copyValue(Object v) {
        if (v instanceof UnmodifiableConfig c) {
            return copy(c);
        }
        if (v instanceof List<?> list) {
            List<Object> out = new ArrayList<>();
            for (Object o : list) {
                out.add(copyValue(o));
            }
            return out;
        }
        return v;
    }

    private static void move(Path from, Path to) throws IOException {
        try {
            Files.move(from, to, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(from, to, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private static void deleteTree(Path p) throws IOException {
        if (!Files.exists(p)) {
            return;
        }
        try (var walk = Files.walk(p)) {
            for (Path x : walk.sorted(Comparator.reverseOrder()).toList()) {
                Files.delete(x);
            }
        }
    }

    private static void deleteQuietly(Path p) {
        try {
            deleteTree(p);
        } catch (IOException | RuntimeException ignored) {
            // the next run deletes a leftover temporary folder first
        }
    }
}
