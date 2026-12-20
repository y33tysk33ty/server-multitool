package servermultitool.core.statuscard;

import java.time.Instant;
import java.util.List;

/**
 * What the game side knows at one moment. {@code mspt} is the average time of a tick in milliseconds, {@code tickRate}
 * the ticks per second the server aims for, memory is in bytes.
 */
public record CardFacts(String server, String address, String motd, int players, int maxPlayers, List<String> names,
                        Instant started, double mspt, double tickRate, String loader, String minecraft, int mods,
                        long memoryUsed, long memoryMax, long worldDay, String weather) {
    public CardFacts {
        names = List.copyOf(names);
    }
}
