package servermultitool.core.playtime;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class MilestonePlannerTest {
    @TempDir Path dir;
    static final List<Milestone> ALL = List.of(new Milestone(300, "player", "", List.of()),
            new Milestone(600, "", "Hi", List.of()), new Milestone(36_000, "player_plus", "", List.of()));
    PlayerRecord r;

    @BeforeEach
    void setUp() {
        r = PlaytimeStore.load(dir.resolve("p.json"), w -> {}).getOrCreate(UUID.randomUUID(), "P");
    }

    List<String> due(long safe) {
        return MilestonePlanner.due(ALL, r, safe).stream().map(Milestone::key).toList();
    }

    @Test
    void nothingBeforeTheFirst() { assertEquals(List.of(), due(299)); }

    @Test
    void dueAtExactlyItsTime() { assertEquals(List.of("player"), due(300)); }

    @Test
    void catchesUpInAscendingOrder() { assertEquals(List.of("player", "time:600", "player_plus"), due(36_000)); }

    @Test
    void givenOnesAreSkipped() {
        r.givenRanks().add("player");
        r.givenRanks().add("time:600");
        assertEquals(List.of("player_plus"), due(36_000));
        assertEquals(List.of(), due(1000));
    }
}
