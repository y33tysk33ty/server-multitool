package servermultitool.core.playtime;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Supplier;

/** All players' records, saved as {@code servermultitool/playtime/players.json}. */
public final class PlaytimeStore {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private final Map<UUID, PlayerRecord> records = new LinkedHashMap<>();
    /** Volatile: the save thread sets it again when a write failed. */
    private volatile boolean dirty;
    private long nameCounter;

    private PlaytimeStore() {}

    /**
     * Loads the data file. Missing → empty store. A file that can't be read at all is set aside as
     * {@code players.json.broken-<time>} and the backup from the save before ({@code players.json.bak}) is used,
     * or an empty store if there's none. Single bad entries are skipped with a warning each, and a copy of the
     * original file is kept. A leftover {@code .tmp} file is ignored.
     */
    public static PlaytimeStore load(Path file, Consumer<String> warn) {
        if (!Files.exists(file)) {
            if (Files.exists(backupOf(file))) {
                try {
                    PlaytimeStore store = read(backupOf(file), warn);
                    store.dirty = true;
                    warn.accept(file.getFileName() + " is missing; loaded its backup " + backupOf(file).getFileName()
                            + " (to start empty, delete both while the server is off)");
                    return store;
                } catch (IOException | RuntimeException e) {
                    warn.accept(file.getFileName() + " is missing and its backup can't be read (" + e.getClass().getSimpleName()
                            + "); started with empty playtime data");
                }
            }
            return new PlaytimeStore();
        }
        try {
            return read(file, warn);
        } catch (IOException | RuntimeException e) {
            Path aside = file.resolveSibling(file.getFileName() + ".broken-" + stamp());
            String moved;
            try {
                Files.move(file, aside, StandardCopyOption.REPLACE_EXISTING);
                moved = "moved it to " + aside.getFileName();
            } catch (IOException moveFail) {
                moved = "couldn't move it aside (" + moveFail + ")";
            }
            Path backup = backupOf(file);
            if (Files.exists(backup)) {
                try {
                    PlaytimeStore store = read(backup, warn);
                    store.dirty = true;
                    warn.accept("Couldn't read " + file.getFileName() + " (" + e + "); " + moved + " and loaded the backup from the "
                            + "save before it (" + backup.getFileName() + ")");
                    return store;
                } catch (IOException | RuntimeException backupFail) {
                    // fall through to an empty store
                }
            }
            warn.accept("Couldn't read " + file.getFileName() + " (" + e + "); " + moved + " and started with empty playtime data");
            return new PlaytimeStore();
        }
    }

    /** Reads a data file, skipping single bad entries. Throws if the file as a whole isn't readable. */
    private static PlaytimeStore read(Path file, Consumer<String> warn) throws IOException {
        String text = Files.readString(file, StandardCharsets.UTF_8);
        if (text.isBlank()) throw new IOException("the file is empty");
        JsonObject root = JsonParser.parseString(text).getAsJsonObject();
        PlaytimeStore store = new PlaytimeStore();
        int skipped = 0;
        JsonObject players = root.getAsJsonObject("players");
        if (players != null) {
            for (Map.Entry<String, JsonElement> e : players.entrySet()) {
                try {
                    store.readEntry(e.getKey(), e.getValue().getAsJsonObject());
                } catch (RuntimeException bad) {
                    skipped++;
                    store.records.remove(safeUuid(e.getKey()));
                    warn.accept("Skipped the broken entry '" + e.getKey() + "' in " + file.getFileName() + " (" + bad + ")");
                }
            }
        }
        if (skipped > 0) {
            Path copy = file.resolveSibling(file.getFileName() + ".broken-" + stamp());
            Files.copy(file, copy, StandardCopyOption.REPLACE_EXISTING);
        }
        store.dirty = skipped > 0;
        return store;
    }

    private void readEntry(String key, JsonObject o) {
        UUID uuid = UUID.fromString(key);
        long seconds = o.has("activeSeconds") ? o.get("activeSeconds").getAsLong() : 0;
        long unconfirmed = o.has("unconfirmedSeconds") ? o.get("unconfirmedSeconds").getAsLong() : 0;
        long nameOrder = o.has("nameOrder") ? o.get("nameOrder").getAsLong() : 0;
        long salaryPaidUpTo = o.has("salaryPaidUpTo") ? o.get("salaryPaidUpTo").getAsLong() : -1;
        List<String> given = new ArrayList<>();
        if (o.has("givenRanks")) for (JsonElement g : o.getAsJsonArray("givenRanks")) given.add(g.getAsString());
        PlayerRecord r = getOrCreate(uuid, o.has("name") ? o.get("name").getAsString() : "");
        r.setSeconds(seconds);
        r.setUnconfirmedSeconds(unconfirmed);
        r.givenRanks().addAll(given);
        if (o.has("unsavedRanks")) for (JsonElement u : o.getAsJsonArray("unsavedRanks")) r.unsavedRanks().add(u.getAsString());
        r.setNameOrder(nameOrder);
        r.setSalaryPaidUpTo(salaryPaidUpTo);
        nameCounter = Math.max(nameCounter, nameOrder);
    }

    private static UUID safeUuid(String key) {
        try {
            return UUID.fromString(key);
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static Path backupOf(Path file) {
        return file.resolveSibling(file.getFileName() + ".bak");
    }

    private static String stamp() {
        return LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss", Locale.ROOT));
    }

    /** One player's data as it was at one moment. */
    private record Row(UUID uuid, String name, long activeSeconds, long unconfirmedSeconds, long nameOrder,
                       long salaryPaidUpTo, List<String> givenRanks, List<String> unsavedRanks) {
    }

    /**
     * Copies everything as it is now, quickly, and clears {@link #isDirty()}. The result builds the file's text, which
     * takes longer and may run on any thread; whoever writes it marks the store again on failure.
     */
    public Supplier<String> capture() {
        dirty = false;
        List<Row> rows = new ArrayList<>(records.size());
        for (PlayerRecord r : records.values()) {
            rows.add(new Row(r.uuid(), r.name(), r.activeSeconds(), r.unconfirmedSeconds(), r.nameOrder(),
                    r.salaryPaidUpTo(), List.copyOf(r.givenRanks()), List.copyOf(r.unsavedRanks())));
        }
        return () -> text(rows);
    }

    /** The whole data file as text, at once. */
    public String snapshot() {
        return capture().get();
    }

    private static String text(List<Row> rows) {
        JsonObject players = new JsonObject();
        for (Row r : rows) {
            JsonObject o = new JsonObject();
            o.addProperty("name", r.name());
            o.addProperty("activeSeconds", r.activeSeconds());
            o.addProperty("unconfirmedSeconds", r.unconfirmedSeconds());
            o.addProperty("nameOrder", r.nameOrder());
            o.addProperty("salaryPaidUpTo", r.salaryPaidUpTo());
            o.add("givenRanks", array(r.givenRanks()));
            if (!r.unsavedRanks().isEmpty()) {
                o.add("unsavedRanks", array(r.unsavedRanks()));
            }
            players.add(r.uuid().toString(), o);
        }
        JsonObject root = new JsonObject();
        root.addProperty("version", 1);
        root.add("players", players);
        return GSON.toJson(root);
    }

    private static JsonArray array(List<String> values) {
        JsonArray a = new JsonArray();
        values.forEach(a::add);
        return a;
    }

    /**
     * Writes the data file safely: a temp file is written and flushed to disk, the current file is kept as
     * {@code players.json.bak}, then the temp file is moved over the real one.
     */
    public static void write(Path file, String text) throws IOException {
        Files.createDirectories(file.toAbsolutePath().getParent());
        Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
        try (FileChannel ch = FileChannel.open(tmp, StandardOpenOption.CREATE, StandardOpenOption.WRITE,
                StandardOpenOption.TRUNCATE_EXISTING)) {
            ByteBuffer buf = ByteBuffer.wrap(text.getBytes(StandardCharsets.UTF_8));
            while (buf.hasRemaining()) ch.write(buf);
            ch.force(true);
        }
        if (Files.exists(file) && Files.size(file) > 0) {
            Files.copy(file, backupOf(file), StandardCopyOption.REPLACE_EXISTING);
        }
        try {
            Files.move(tmp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException atomicFail) {
            Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    /** The player's record, created if new; the stored name is updated to {@code name}. */
    public PlayerRecord getOrCreate(UUID uuid, String name) {
        PlayerRecord r = records.get(uuid);
        if (r == null) {
            r = new PlayerRecord(uuid, name, this::markDirty);
            records.put(uuid, r);
            r.setNameOrder(++nameCounter);
            dirty = true;
        } else if (name != null && !name.equals(r.name())) {
            r.setName(name);
            r.setNameOrder(++nameCounter);
        }
        return r;
    }

    public Optional<PlayerRecord> get(UUID uuid) {
        return Optional.ofNullable(records.get(uuid));
    }

    public Collection<PlayerRecord> all() {
        return Collections.unmodifiableCollection(records.values());
    }

    /** Finds a player by last known name, ignoring case; if several have it, whoever took it last. */
    public Optional<PlayerRecord> findByName(String name) {
        return records.values().stream().filter(r -> r.name().equalsIgnoreCase(name))
                .max(Comparator.comparingLong(PlayerRecord::nameOrder));
    }

    /** Players with the most active time first; ties by name. */
    public List<PlayerRecord> top(int n) {
        return records.values().stream()
                .sorted(Comparator.comparingLong(PlayerRecord::activeSeconds).reversed()
                        .thenComparing(PlayerRecord::name, String.CASE_INSENSITIVE_ORDER))
                .limit(n).toList();
    }

    public boolean isDirty() { return dirty; }

    /** There is something to save. */
    public void markDirty() { dirty = true; }
}
