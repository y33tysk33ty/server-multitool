package servermultitool.core.statuscard;

import java.time.LocalDate;
import java.util.Collection;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

/** Today's numbers for the card: chat messages, different players, and the most online at once. */
public final class DayStats {
    private LocalDate day;
    private int chatMessages;
    private final Set<UUID> players = new HashSet<>();
    private int peakOnline;

    public DayStats(LocalDate day) {
        this.day = day;
    }

    /** Restores saved numbers (used by {@link CardState}). */
    DayStats(LocalDate day, int chatMessages, Collection<UUID> players, int peakOnline) {
        this.day = day;
        this.chatMessages = Math.max(0, chatMessages);
        this.players.addAll(players);
        this.peakOnline = Math.max(0, peakOnline);
    }

    public LocalDate day() {
        return day;
    }

    public int chatMessages() {
        return chatMessages;
    }

    public int players() {
        return players.size();
    }

    public int peakOnline() {
        return peakOnline;
    }

    Set<UUID> playerIds() {
        return Set.copyOf(players);
    }

    public void chat() {
        chatMessages++;
    }

    public void joined(UUID id, int onlineNow) {
        players.add(id);
        online(onlineNow);
    }

    public void online(int onlineNow) {
        peakOnline = Math.max(peakOnline, onlineNow);
    }

    /** Starts a new day if {@code today} differs; players online right now count toward it. True when it did. */
    public boolean rollTo(LocalDate today, Collection<UUID> onlineNow) {
        if (today.equals(day)) {
            return false;
        }
        day = today;
        chatMessages = 0;
        players.clear();
        players.addAll(onlineNow);
        peakOnline = onlineNow.size();
        return true;
    }
}
