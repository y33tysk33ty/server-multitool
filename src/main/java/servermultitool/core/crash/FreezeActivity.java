package servermultitool.core.crash;

import java.io.BufferedReader;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.Properties;
import servermultitool.core.activity.ActivityEntry;
import servermultitool.core.alert.Location;
import servermultitool.core.text.Texts;

/** Small helpers for the freeze watcher: the activity hint and the vanilla watchdog limit. Never throw. */
public final class FreezeActivity {
    /** Vanilla's default {@code max-tick-time}. */
    public static final long VANILLA_MAX_TICK_MILLIS = 60_000L;

    private FreezeActivity() {
    }

    /**
     * The newest interaction with a block of the stuck mod within {@code windowMillis}: where it was and who did it
     * (the caller only ever shows the player as "nearby, not blamed"). Empty for an unknown mod or no match.
     */
    public static Optional<ActivityHint> hint(Texts t, List<ActivityEntry> entries, ModGuess guess, long nowMillis,
                                              long windowMillis) {
        try {
            if (entries == null || guess == null || guess.modId() == null || ModGuess.UNKNOWN.equals(guess.modId())
                    || ModGuess.MINECRAFT.equals(guess.modId())) {
                return Optional.empty();
            }
            ActivityEntry best = null;
            for (ActivityEntry e : entries) {
                if (e == null || nowMillis - e.timeMillis() > windowMillis) {
                    continue;
                }
                if (!guess.modId().equals(e.targetNamespace())) {
                    continue;
                }
                if (best == null || e.timeMillis() >= best.timeMillis()) {
                    best = e;
                }
            }
            if (best == null) {
                return Optional.empty();
            }
            String place = new Location(best.dimension(), best.x(), best.y(), best.z()).describe();
            String where = best.target() == null || best.target().isBlank() ? place
                    : t.get("crash.where.thing", best.target(), place);
            Optional<String> player = best.playerName() == null || best.playerName().isBlank() ? Optional.empty()
                    : Optional.of(best.playerName());
            return Optional.of(new ActivityHint(Optional.of(where), player));
        } catch (RuntimeException e) {
            return Optional.empty();
        }
    }

    /** The watchdog limit in ms from a {@code max-tick-time} value; 0 when the watchdog is off (-1 or 0). */
    public static long watchdogMillis(long maxTickTime) {
        return maxTickTime > 0 ? maxTickTime : 0L;
    }

    /**
     * Reads {@code max-tick-time} from a {@code server.properties} file. A missing file, key or bad value gives
     * vanilla's default (60 s): the safer guess, since it only makes "still frozen" come sooner.
     */
    public static long watchdogMillis(Path serverProperties) {
        try (BufferedReader r = Files.newBufferedReader(serverProperties, StandardCharsets.UTF_8)) {
            Properties p = new Properties();
            p.load(r);
            String v = p.getProperty("max-tick-time");
            if (v == null) {
                return VANILLA_MAX_TICK_MILLIS;
            }
            return watchdogMillis(Long.parseLong(v.trim()));
        } catch (IOException | RuntimeException e) {
            return VANILLA_MAX_TICK_MILLIS;
        }
    }
}
