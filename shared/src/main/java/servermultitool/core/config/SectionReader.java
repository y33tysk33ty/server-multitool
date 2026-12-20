package servermultitool.core.config;

import com.electronwill.nightconfig.core.CommentedConfig;
import com.electronwill.nightconfig.core.Config;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

/**
 * Reads typed keys from one section of the settings file (or from the file root when the prefix is empty). A
 * missing key is added with its default and a comment; a wrong type or out-of-range value gives one warning and the
 * default, and is left untouched in the file (unless the reader is {@link #repairing() repairing}). Names are
 * relative to the section. Every full path read is recorded in {@link #readPaths()}.
 */
public final class SectionReader {
    private final CommentedConfig config;
    private final String prefix;
    private final Consumer<String> warn;
    private final AtomicBoolean changed;
    private final Set<String> readPaths;
    /** Parents found holding a plain value where a section belongs; each is warned about once. */
    private final Set<String> badParents;
    private final boolean repair;

    public SectionReader(CommentedConfig config, String prefix, Consumer<String> warn) {
        this(config, prefix, warn, new AtomicBoolean(), new LinkedHashSet<>(), new LinkedHashSet<>(), false);
    }

    private SectionReader(CommentedConfig config, String prefix, Consumer<String> warn, AtomicBoolean changed,
            Set<String> readPaths, Set<String> badParents, boolean repair) {
        this.config = config;
        this.prefix = prefix;
        this.warn = warn;
        this.changed = changed;
        this.readPaths = readPaths;
        this.badParents = badParents;
        this.repair = repair;
    }

    /** A reader for another section of the same file; it shares this reader's {@link #changed()} flag and paths. */
    public SectionReader section(String newPrefix) {
        return new SectionReader(config, newPrefix, warn, changed, readPaths, badParents, repair);
    }

    /** A copy in repair mode: an invalid value is replaced by the default in the config (used by migration). */
    public SectionReader repairing() {
        return new SectionReader(config, prefix, warn, changed, readPaths, badParents, true);
    }

    /** True once any default or comment was added to the config, so the file needs saving. */
    public boolean changed() {
        return changed.get();
    }

    /** Full dotted paths of every key read through a typed getter so far, shared across {@link #section}. */
    public Set<String> readPaths() {
        return readPaths;
    }

    private String full(String name) {
        return prefix.isEmpty() ? name : prefix + "." + name;
    }

    void warn(String message) {
        warn.accept(message);
    }

    /** One warning about a key, for extra checks a module does on a value this reader returned. */
    public void warnKey(String name, String message) {
        warn.accept("config: " + full(name) + " " + message);
    }

    /** Returns the value, or null if the key is missing (after adding the default and its comment). */
    Object raw(String name, Object defaultValue, String comment) {
        return rawComment(name, defaultValue, " " + comment, false);
    }

    /**
     * Like {@link #raw}, but the comment is written exactly as given (help, {@code Allowed} and {@code Default}) and
     * is also added to an existing key that has no comment, like the typed getters with help do.
     */
    Object rawWithHelp(String name, Object defaultValue, String comment) {
        return rawComment(name, defaultValue, comment, true);
    }

    private Object rawComment(String name, Object defaultValue, String comment, boolean fillMissingComment) {
        String fullName = full(name);
        readPaths.add(fullName);
        List<String> path = List.of(fullName.split("\\."));
        if (!parentsAreSections(path)) {
            return null;
        }
        Object v = config.get(path);
        if (v == null) {
            config.set(path, defaultValue);
            config.setComment(path, comment);
            changed.set(true);
        } else if (fillMissingComment) {
            String existing = config.getComment(path);
            if (existing == null || existing.isBlank()) {
                config.setComment(path, comment);
                changed.set(true);
            }
        }
        return v;
    }

    /**
     * Checks that every parent of {@code path} is a section (or missing). A parent holding a plain value gets one
     * warning (once per parent) and the keys under it their defaults, the value left as it is; in repair mode it is
     * replaced by an empty section instead. Setting a key under such a value would throw.
     */
    private boolean parentsAreSections(List<String> path) {
        for (int i = 1; i < path.size(); i++) {
            List<String> parent = path.subList(0, i);
            Object p = config.get(parent);
            if (p == null) {
                return true; // missing parents are created as sections when the key is added
            }
            if (p instanceof Config) {
                continue;
            }
            String parentName = String.join(".", parent);
            readPaths.add(parentName); // already warned about here; not "unknown" as well
            if (badParents.add(parentName)) {
                warn.accept("config: " + parentName + " must be a section ({ ... }), using defaults");
            }
            if (!repair) {
                return false;
            }
            config.set(parent, Jsonc.ordered());
            changed.set(true);
            return true;
        }
        return true;
    }

    /** Gives an existing section ({@code { ... }}) a comment of its own, unless it already has one. */
    public void sectionHelp(String name, String comment) {
        List<String> path = List.of(full(name).split("\\."));
        if (config.get(path) instanceof Config) {
            String existing = config.getComment(path);
            if (existing == null || existing.isBlank()) {
                config.setComment(path, comment);
                changed.set(true);
            }
        }
    }

    /** Replaces an invalid value by the default in repair mode. */
    void repairTo(String name, Object def) {
        if (repair) {
            List<String> path = List.of(full(name).split("\\."));
            if (parentsAreSections(path)) {
                config.set(path, def);
                changed.set(true);
            }
        }
    }

    private static String helpComment(String help, String allowed, Object def) {
        return help + (allowed == null ? "" : "\nAllowed: " + allowed + ". Default: " + def + ".");
    }

    // ---------------------------------------------------------------- numbers

    public int intKey(String name, int def, int min, int max, String range) {
        return (int) longKey(name, def, min, max, range);
    }

    public int intKey(String name, int def, int min, int max, String range, String help) {
        return (int) longKey(name, def, min, max, range, help);
    }

    public long longKey(String name, long def, long min, long max, String range) {
        return longValue(rawComment(name, def, " " + range, false), name, def, min, max, range);
    }

    public long longKey(String name, long def, long min, long max, String range, String help) {
        return longValue(rawComment(name, def, helpComment(help, range, def), true), name, def, min, max, range);
    }

    private long longValue(Object v, String name, long def, long min, long max, String range) {
        if (v == null) {
            return def;
        }
        if (v instanceof Integer || v instanceof Long) {
            long n = ((Number) v).longValue();
            if (n >= min && n <= max) {
                return n;
            }
            warn.accept("config: " + full(name) + " = " + n + " is out of range (" + range + "), using default "
                    + def);
        } else {
            warn.accept("config: " + full(name) + " must be a whole number (" + range + "), using default " + def);
        }
        repairTo(name, def);
        return def;
    }

    public double doubleKey(String name, double def, double min, double max, String range) {
        return doubleValue(rawComment(name, def, " " + range, false), name, def, min, max, range);
    }

    public double doubleKey(String name, double def, double min, double max, String range, String help) {
        return doubleValue(rawComment(name, def, helpComment(help, range, def), true), name, def, min, max, range);
    }

    private double doubleValue(Object v, String name, double def, double min, double max, String range) {
        if (v == null) {
            return def;
        }
        if (v instanceof Number n) {
            double d = n.doubleValue();
            if (d >= min && d <= max) {
                return d;
            }
            warn.accept("config: " + full(name) + " = " + d + " is out of range (" + range + "), using default "
                    + def);
        } else {
            warn.accept("config: " + full(name) + " must be a number (" + range + "), using default " + def);
        }
        repairTo(name, def);
        return def;
    }

    // ---------------------------------------------------------------- bool, text, list

    /** Bool with a help text; the comment is the help plus {@code Allowed: true or false. Default: <def>.}. */
    public boolean boolKey(String name, boolean def, String help) {
        return boolValue(rawComment(name, def, helpComment(help, "true or false", def), true), name, def);
    }

    private boolean boolValue(Object v, String name, boolean def) {
        if (v == null) {
            return def;
        }
        if (v instanceof Boolean b) {
            return b;
        }
        warn.accept("config: " + full(name) + " must be true or false, using default " + def);
        repairTo(name, def);
        return def;
    }

    /** Text with a help text; the comment is the help plus the default (no {@code Allowed} line). */
    public String stringKey(String name, String def, String help) {
        return stringValue(rawComment(name, def, textComment(help, "\"" + def + "\""), true), name, def);
    }

    private static String textComment(String help, String shownDefault) {
        return help + "\nDefault: " + shownDefault + ".";
    }

    private String stringValue(Object v, String name, String def) {
        if (v == null) {
            return def;
        }
        if (v instanceof String s) {
            return s;
        }
        warn.accept("config: " + full(name) + " must be text, using default");
        repairTo(name, def);
        return def;
    }

    /** List of text with a help text; the comment is the help plus the default. */
    public List<String> stringListKey(String name, List<String> def, String help) {
        return listValue(rawComment(name, new ArrayList<>(def), textComment(help, def.toString()), true), name, def);
    }

    private List<String> listValue(Object v, String name, List<String> def) {
        if (v == null) {
            return def;
        }
        if (v instanceof List<?> list) {
            List<String> out = new ArrayList<>();
            for (Object o : list) {
                if (!(o instanceof String s)) {
                    warn.accept("config: " + full(name) + " must be a list of text entries, using default " + def);
                    repairTo(name, new ArrayList<>(def));
                    return def;
                }
                out.add(s);
            }
            return out;
        }
        warn.accept("config: " + full(name) + " must be a list of text entries, using default " + def);
        repairTo(name, new ArrayList<>(def));
        return def;
    }

    // ---------------------------------------------------------------- free-form object

    /**
     * Reads a free-form object (such as {@code webhooks}) as a name to value map. A missing key adds {@code {}} with
     * the comment; a wrong type gives a warning and an empty map.
     */
    public Map<String, Object> objectKey(String name, String help) {
        Object v = rawComment(name, Jsonc.ordered(), help, true);
        Map<String, Object> out = new LinkedHashMap<>();
        if (v == null) {
            return out;
        }
        if (v instanceof Config c) {
            for (Config.Entry e : c.entrySet()) {
                out.put(e.getKey(), e.getValue());
            }
            return out;
        }
        warn.accept("config: " + full(name) + " must be an object ({ ... }), ignoring it");
        repairTo(name, Jsonc.ordered());
        return out;
    }

    /**
     * Reads a list of objects (such as playtime milestones), each as a name to value map. A missing key adds
     * {@code []} with the comment; a wrong type gives a warning and an empty list. An entry that is not an object gives
     * a warning with its number and is left empty in the result, so the other entries keep their numbers.
     */
    public List<Map<String, Object>> objectListKey(String name, String help) {
        return objectListKey(name, List.of(), help);
    }

    /** Like {@link #objectListKey(String, String)}, but a missing key or a wrong type gives {@code def}. */
    public List<Map<String, Object>> objectListKey(String name, List<Map<String, Object>> def, String help) {
        Object v = rawComment(name, configs(def), help, true);
        if (v == null) {
            return def;
        }
        if (!(v instanceof List<?> list)) {
            warn.accept("config: " + full(name) + " must be a list ([ ... ]), "
                    + (def.isEmpty() ? "ignoring it" : "using default"));
            repairTo(name, configs(def));
            return def;
        }
        List<Map<String, Object>> out = new ArrayList<>();
        for (int i = 0; i < list.size(); i++) {
            Map<String, Object> entry = new LinkedHashMap<>();
            if (list.get(i) instanceof Config c) {
                for (Config.Entry e : c.entrySet()) {
                    entry.put(e.getKey(), e.getValue());
                }
            } else {
                warn.accept("config: " + full(name) + " entry " + (i + 1) + " must be an object ({ ... }); skipping it");
            }
            out.add(entry);
        }
        return out;
    }

    private static List<Object> configs(List<Map<String, Object>> entries) {
        List<Object> out = new ArrayList<>();
        for (Map<String, Object> e : entries) {
            CommentedConfig c = Jsonc.ordered();
            e.forEach((k, value) -> c.set(List.of(k), value));
            out.add(c);
        }
        return out;
    }
}
