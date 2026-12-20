package servermultitool.core.statuscard;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class DayStatsTest {
    static final LocalDate DAY = LocalDate.of(2026, 12, 5);
    final UUID a = UUID.randomUUID();
    final UUID b = UUID.randomUUID();

    @Test
    void countsChatMessages() {
        DayStats s = new DayStats(DAY);
        s.chat();
        s.chat();
        s.chat();
        assertEquals(3, s.chatMessages());
    }

    @Test
    void samePlayerJoiningTwiceCountsOnce() {
        DayStats s = new DayStats(DAY);
        s.joined(a, 1);
        s.joined(a, 1);
        s.joined(b, 2);
        assertEquals(2, s.players());
    }

    @Test
    void peakKeepsTheHighest() {
        DayStats s = new DayStats(DAY);
        s.joined(a, 1);
        s.joined(b, 2);
        s.online(1);
        s.online(0);
        assertEquals(2, s.peakOnline());
    }

    @Test
    void rollToSameDayChangesNothing() {
        DayStats s = new DayStats(DAY);
        s.chat();
        s.joined(a, 1);
        assertFalse(s.rollTo(DAY, List.of(a)));
        assertEquals(1, s.chatMessages());
        assertEquals(1, s.players());
    }

    @Test
    void rollToNextDayResetsAndCountsWhoIsOnline() {
        DayStats s = new DayStats(DAY);
        s.chat();
        s.joined(a, 1);
        s.joined(b, 2);
        s.joined(UUID.randomUUID(), 3);
        assertTrue(s.rollTo(DAY.plusDays(1), List.of(a, b)));
        assertEquals(DAY.plusDays(1), s.day());
        assertEquals(0, s.chatMessages());
        assertEquals(2, s.players());
        assertEquals(2, s.peakOnline());
    }
}
