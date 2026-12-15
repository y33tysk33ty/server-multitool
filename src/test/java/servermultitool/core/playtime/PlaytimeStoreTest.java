package servermultitool.core.playtime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class PlaytimeStoreTest {
    @TempDir Path dir;
    final List<String> warnings = new ArrayList<>();
    final UUID a = UUID.fromString("00000000-0000-0000-0000-00000000000a");
    final UUID b = UUID.fromString("00000000-0000-0000-0000-00000000000b");

    Path file() { return dir.resolve("playtime").resolve("players.json"); }

    static void save(PlaytimeStore s, Path file) {
        try {
            PlaytimeStore.write(file, s.snapshot());
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    @Test
    void roundTrip() {
        PlaytimeStore s = PlaytimeStore.load(file(), warnings::add);
        PlayerRecord ra = s.getOrCreate(a, "Alice");
        ra.addSeconds(500);
        ra.givenRanks().add("player");
        ra.givenRanks().add("player_plus");
        s.getOrCreate(b, "Bob").setSeconds(42);
        save(s, file());

        PlaytimeStore t = PlaytimeStore.load(file(), warnings::add);
        PlayerRecord la = t.get(a).orElseThrow();
        assertEquals("Alice", la.name());
        assertEquals(500, la.activeSeconds());
        assertEquals(List.of("player", "player_plus"), List.copyOf(la.givenRanks()));
        assertEquals(42, t.get(b).orElseThrow().activeSeconds());
        assertTrue(warnings.isEmpty(), warnings.toString());
    }

    @Test
    void missingFileGivesEmptyStore() {
        PlaytimeStore s = PlaytimeStore.load(file(), warnings::add);
        assertTrue(s.top(10).isEmpty());
        assertTrue(warnings.isEmpty());
    }

    @Test
    void brokenFileIsSetAsideAndStoreIsEmpty() throws Exception {
        Files.createDirectories(file().getParent());
        Files.writeString(file(), "{ not json");
        PlaytimeStore s = PlaytimeStore.load(file(), warnings::add);
        assertTrue(s.top(10).isEmpty());
        assertEquals(1, warnings.size());
        try (Stream<Path> files = Files.list(file().getParent())) {
            assertTrue(files.anyMatch(p -> p.getFileName().toString().startsWith("players.json.broken-")));
        }
    }

    @Test
    void loadIgnoresLeftoverTempFile() throws Exception {
        PlaytimeStore s = PlaytimeStore.load(file(), warnings::add);
        s.getOrCreate(a, "Alice").setSeconds(77);
        save(s, file());
        Files.writeString(file().resolveSibling("players.json.tmp"), "garbage{");
        PlaytimeStore t = PlaytimeStore.load(file(), warnings::add);
        assertEquals(77, t.get(a).orElseThrow().activeSeconds());
    }

    @Test
    void saveReplacesLeftoverTempFile() throws Exception {
        Files.createDirectories(file().getParent());
        Files.writeString(file().resolveSibling("players.json.tmp"), "garbage{");
        PlaytimeStore s = PlaytimeStore.load(file(), warnings::add);
        s.getOrCreate(a, "Alice").setSeconds(5);
        save(s, file());
        assertEquals(5, PlaytimeStore.load(file(), warnings::add).get(a).orElseThrow().activeSeconds());
    }

    @Test
    void findByNameIsCaseInsensitiveAndUsesLatestName() {
        PlaytimeStore s = PlaytimeStore.load(file(), warnings::add);
        s.getOrCreate(a, "OldName").setName("NewName");
        assertTrue(s.findByName("newname").isPresent());
        assertFalse(s.findByName("OldName").isPresent());
    }

    @Test
    void getOrCreateUpdatesName() {
        PlaytimeStore s = PlaytimeStore.load(file(), warnings::add);
        s.getOrCreate(a, "OldName");
        assertEquals("NewName", s.getOrCreate(a, "NewName").name());
    }

    @Test
    void topOrdersBySecondsThenName() {
        PlaytimeStore s = PlaytimeStore.load(file(), warnings::add);
        s.getOrCreate(a, "Zed").setSeconds(10);
        s.getOrCreate(b, "Amy").setSeconds(10);
        s.getOrCreate(UUID.randomUUID(), "Max").setSeconds(99);
        assertEquals(List.of("Max", "Amy", "Zed"), s.top(10).stream().map(PlayerRecord::name).toList());
        assertEquals(1, s.top(1).size());
    }

    @Test
    void addSecondsNeverBelowZero() {
        PlaytimeStore s = PlaytimeStore.load(file(), warnings::add);
        PlayerRecord r = s.getOrCreate(a, "A");
        r.addSeconds(5);
        r.addSeconds(-50);
        assertEquals(0, r.activeSeconds());
    }

    @Test
    void dirtyTracksChangesUntilSaved() {
        PlaytimeStore s = PlaytimeStore.load(file(), warnings::add);
        assertFalse(s.isDirty());
        s.getOrCreate(a, "A").addSeconds(1);
        assertTrue(s.isDirty());
        save(s, file());
        assertFalse(s.isDirty());
        s.get(a).orElseThrow().givenRanks().add("player");
        assertTrue(s.isDirty());
    }

    long secondsIn(PlaytimeStore s) { return s.get(a).map(PlayerRecord::activeSeconds).orElse(-1L); }

    @Test
    void saveKeepsBackupOfPreviousFile() {
        PlaytimeStore s = PlaytimeStore.load(file(), warnings::add);
        s.getOrCreate(a, "Alice").setSeconds(5);
        save(s, file());
        s.get(a).orElseThrow().setSeconds(9);
        save(s, file());
        assertEquals(5, secondsIn(PlaytimeStore.load(file().resolveSibling("players.json.bak"), warnings::add)));
        assertEquals(9, secondsIn(PlaytimeStore.load(file(), warnings::add)));
    }

    @Test
    void emptyFileFallsBackToBackup() throws Exception {
        PlaytimeStore s = PlaytimeStore.load(file(), warnings::add);
        s.getOrCreate(a, "Alice").setSeconds(5);
        save(s, file());
        s.get(a).orElseThrow().setSeconds(9);
        save(s, file());
        Files.writeString(file(), ""); // what a power cut mid-save can leave behind
        PlaytimeStore t = PlaytimeStore.load(file(), warnings::add);
        assertEquals(5, secondsIn(t));
        assertEquals(1, warnings.size(), warnings.toString());
        assertTrue(warnings.get(0).contains("backup"), warnings.get(0));
    }

    @Test
    void badEntryIsSkippedOthersKept() throws Exception {
        Files.createDirectories(file().getParent());
        Files.writeString(file(), """
                { "version": 1, "players": {
                  "00000000-0000-0000-0000-00000000000a": { "name": "Alice", "activeSeconds": 77, "givenRanks": ["player"] },
                  "not-a-uuid": { "name": "Typo", "activeSeconds": 5 },
                  "00000000-0000-0000-0000-00000000000b": { "name": "Bob", "activeSeconds": "lots" }
                } }
                """);
        PlaytimeStore s = PlaytimeStore.load(file(), warnings::add);
        assertEquals(77, secondsIn(s));
        assertTrue(s.get(b).isEmpty());
        assertEquals(2, warnings.size(), warnings.toString());
        assertTrue(Files.exists(file()), "the file itself stays in place");
        try (Stream<Path> files = Files.list(file().getParent())) {
            assertTrue(files.anyMatch(p -> p.getFileName().toString().startsWith("players.json.broken-")),
                    "a copy of the original is kept");
        }
    }

    @Test
    void sameNamePicksWhoeverTookItLast() {
        PlaytimeStore s = PlaytimeStore.load(file(), warnings::add);
        s.getOrCreate(a, "Bob");
        s.getOrCreate(b, "Alice");
        s.getOrCreate(b, "Bob"); // b renamed to a name a still has on record
        assertEquals(b, s.findByName("bob").orElseThrow().uuid());
        save(s, file());
        assertEquals(b, PlaytimeStore.load(file(), warnings::add).findByName("BOB").orElseThrow().uuid());
    }

    @Test
    void salaryClockSurvivesSaveAndLoad(@org.junit.jupiter.api.io.TempDir java.nio.file.Path tmp) {
        java.nio.file.Path f = tmp.resolve("players.json");
        PlaytimeStore s = PlaytimeStore.load(f, m -> {});
        java.util.UUID id = java.util.UUID.randomUUID();
        PlayerRecord r = s.getOrCreate(id, "A");
        org.junit.jupiter.api.Assertions.assertEquals(-1, r.salaryPaidUpTo(), "new record: clock not started");
        r.setSalaryPaidUpTo(1800);
        org.junit.jupiter.api.Assertions.assertTrue(s.isDirty());
        save(s, f);
        org.junit.jupiter.api.Assertions.assertEquals(1800,
                PlaytimeStore.load(f, m -> {}).get(id).orElseThrow().salaryPaidUpTo());
    }

    @Test
    void oldDataFileHasNoSalaryClock(@org.junit.jupiter.api.io.TempDir java.nio.file.Path tmp) throws Exception {
        java.nio.file.Path f = tmp.resolve("players.json");
        String id = java.util.UUID.randomUUID().toString();
        java.nio.file.Files.writeString(f, "{ \"version\": 1, \"players\": { \"" + id
                + "\": { \"name\": \"A\", \"activeSeconds\": 5000, \"givenRanks\": [] } } }");
        org.junit.jupiter.api.Assertions.assertEquals(-1,
                PlaytimeStore.load(f, m -> {}).get(java.util.UUID.fromString(id)).orElseThrow().salaryPaidUpTo());
    }

    @Test
    void oldModFileLoads() throws Exception {
        Files.createDirectories(file().getParent());
        Files.writeString(file(), """
                {
                  "version": 1,
                  "players": {
                    "00000000-0000-0000-0000-00000000000a": {
                      "name": "Alice",
                      "activeSeconds": 36000,
                      "unconfirmedSeconds": 12,
                      "nameOrder": 3,
                      "salaryPaidUpTo": 35100,
                      "givenRanks": [
                        "player",
                        "player_plus"
                      ]
                    }
                  }
                }
                """);
        PlayerRecord r = PlaytimeStore.load(file(), warnings::add).get(a).orElseThrow();
        assertEquals("Alice", r.name());
        assertEquals(36000, r.activeSeconds());
        assertEquals(35988, r.safeSeconds());
        assertEquals(35100, r.salaryPaidUpTo());
        assertEquals(List.of("player", "player_plus"), List.copyOf(r.givenRanks()));
        assertTrue(warnings.isEmpty(), warnings.toString());
    }

    @Test
    void missingFileWithABackupLoadsTheBackup() throws Exception {
        PlaytimeStore s = PlaytimeStore.load(file(), warnings::add);
        s.getOrCreate(a, "Alice").setSeconds(5);
        save(s, file());
        Files.move(file(), file().resolveSibling("players.json.bak"));
        PlaytimeStore t = PlaytimeStore.load(file(), warnings::add);
        assertEquals(5, secondsIn(t));
        assertTrue(t.isDirty());
        assertEquals(1, warnings.size(), warnings.toString());
    }

    @Test
    void ranksNotYetInAWorldSaveAreRemembered() {
        PlaytimeStore s = PlaytimeStore.load(file(), warnings::add);
        s.getOrCreate(a, "Alice").unsavedRanks().add("vip");
        save(s, file());
        PlaytimeStore t = PlaytimeStore.load(file(), warnings::add);
        assertEquals(java.util.Set.of("vip"), t.get(a).orElseThrow().unsavedRanks());
        assertFalse(t.isDirty());
        t.get(a).orElseThrow().unsavedRanks().clear();
        assertTrue(t.isDirty());
    }

    @Test
    void captureKeepsTheMomentItWasTaken() throws Exception {
        PlaytimeStore s = PlaytimeStore.load(file(), warnings::add);
        PlayerRecord r = s.getOrCreate(a, "Alice");
        r.setSeconds(5);
        r.givenRanks().add("player");
        java.util.function.Supplier<String> text = s.capture();
        assertFalse(s.isDirty());
        r.setSeconds(9);
        r.givenRanks().add("later");
        PlaytimeStore.write(file(), text.get()); // on the save thread in the game
        PlayerRecord saved = PlaytimeStore.load(file(), warnings::add).get(a).orElseThrow();
        assertEquals(5, saved.activeSeconds());
        assertEquals(List.of("player"), List.copyOf(saved.givenRanks()));
    }
}
