package servermultitool.core.playtime;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.UUID;
import org.junit.jupiter.api.Test;

class CommandTextTest {
    @Test
    void fillsPlaceholders() {
        UUID id = UUID.fromString("00000000-0000-0000-0000-000000000001");
        assertEquals("say Bob reached player_plus after 10h",
                CommandText.fill("/say {player} reached {rank} after {time}", "Bob", id, "player_plus", 36000));
        assertEquals("tag 00000000-0000-0000-0000-000000000001 add x",
                CommandText.fill("tag {uuid} add x", "Bob", id, "r", 1));
    }

    @Test
    void textPutInIsNotFilledAgain() {
        UUID id = UUID.fromString("00000000-0000-0000-0000-000000000001");
        assertEquals("say {time} 1s", CommandText.fill("say {rank} {time}", "Bob", id, "{time}", 1));
    }
}
