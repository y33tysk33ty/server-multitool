package servermultitool.core.config;

import com.electronwill.nightconfig.core.CommentedConfig;
import com.electronwill.nightconfig.core.Config;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;

/** Loads and saves one commented-JSON config file (UTF-8, atomic writes, {@code _configVersion} first). */
public final class ConfigFile {
    public static final int CURRENT_VERSION = 1;
    public static final String VERSION_KEY = "_configVersion";
    public static final String VERSION_COMMENT = "DO NOT MODIFY: used by Server MultiTool for automatic config updates.";

    private ConfigFile() {}

    /** The parsed config, and whether the file could be read (a missing file is an empty, readable config). */
    public record Loaded(CommentedConfig config, boolean readable) {}

    public static Loaded load(Path file, Consumer<String> warn) {
        String name = file.getFileName().toString();
        if (!Files.exists(file)) {
            return new Loaded(Jsonc.ordered(), true);
        }
        try {
            String text = new String(Files.readAllBytes(file), StandardCharsets.UTF_8);
            return new Loaded(Jsonc.parse(text), true);
        } catch (JsoncException e) {
            warn.accept("config: " + name + " could not be read (" + e.getMessage()
                    + "); fix that line or delete the file to get a fresh one, the file was not changed");
        } catch (IOException e) {
            warn.accept("config: " + name + " could not be read (file access error); the file was not changed");
        }
        return new Loaded(Jsonc.ordered(), false);
    }

    public static void save(Path file, CommentedConfig c, String header) throws IOException {
        c.set(List.of(VERSION_KEY), CURRENT_VERSION);
        c.setComment(List.of(VERSION_KEY), VERSION_COMMENT);
        CommentedConfig toWrite = c;
        List<CommentedConfig.Entry> entries = new ArrayList<>(c.entrySet());
        if (!entries.isEmpty() && !entries.get(0).getKey().equals(VERSION_KEY)) {
            toWrite = Jsonc.ordered();
            copyEntry(toWrite, c, VERSION_KEY);
            for (CommentedConfig.Entry e : entries) {
                if (!e.getKey().equals(VERSION_KEY)) copyEntry(toWrite, c, e.getKey());
            }
        }
        byte[] bytes = Jsonc.write(toWrite, header).getBytes(StandardCharsets.UTF_8);
        Path dir = file.toAbsolutePath().getParent();
        Files.createDirectories(dir);
        Path tmp = Files.createTempFile(dir, file.getFileName().toString(), ".tmp");
        try {
            Files.write(tmp, bytes);
            try {
                Files.move(tmp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(tmp);
        }
    }

    private static void copyEntry(CommentedConfig to, CommentedConfig from, String key) {
        List<String> path = List.of(key);
        to.set(path, from.get(path));
        String comment = from.getComment(path);
        if (comment != null) to.setComment(path, comment);
    }

    /**
     * One warning for the whole file listing unknown dotted key paths (names only, never values). Skips
     * {@code _configVersion}, every path in {@code knownPaths} (and so what is under it) and anything under a
     * free-form prefix.
     */
    public static void warnUnknownKeys(CommentedConfig c, Set<String> knownPaths, Set<String> freeFormPrefixes,
            String fileName, Consumer<String> warn) {
        List<String> unknown = new ArrayList<>();
        collectUnknown(c, "", knownPaths, freeFormPrefixes, unknown);
        if (!unknown.isEmpty()) {
            warn.accept("config: " + fileName + " has keys this version does not use (ignored): "
                    + String.join(", ", unknown));
        }
    }

    private static void collectUnknown(Config section, String prefix, Set<String> known, Set<String> freeForm,
            List<String> out) {
        for (Config.Entry e : section.entrySet()) {
            String path = prefix.isEmpty() ? e.getKey() : prefix + "." + e.getKey();
            if (prefix.isEmpty() && path.equals(VERSION_KEY)) continue;
            if (known.contains(path) || freeForm.contains(path) || underFreeForm(path, freeForm)) continue;
            if (e.getValue() instanceof Config sub && !sub.isEmpty() && !hasLink(e.getKey())) {
                collectUnknown(sub, path, known, freeForm, out);
            } else {
                // never recursed into a link key, so only this last key can be one
                out.add(hasLink(e.getKey()) ? (prefix.isEmpty() ? "" : prefix + ".") + LINK_KEY : path);
            }
        }
    }

    private static final String LINK_KEY = "<looks like a link>";

    /** A webhook link pasted as a key must never be shown; any link has a {@code /} and no setting name does. */
    private static boolean hasLink(String key) {
        return key.contains("/");
    }

    private static boolean underFreeForm(String path, Set<String> freeForm) {
        for (String p : freeForm) {
            if (path.startsWith(p + ".")) return true;
        }
        return false;
    }
}
