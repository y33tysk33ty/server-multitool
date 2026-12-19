package servermultitool.core.lag.fix;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/** Single-use, expiring tokens that stand for one fix. At most 1 000 live tokens; the oldest are dropped. */
public final class FixTokens {
    static final int MAX_LIVE = 1000;
    private static final String ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_";
    private static final int LENGTH = 12;

    private record Entry(FixTarget target, Instant expires) {}

    private final Clock clock;
    private Duration ttl;
    private final SecureRandom random = new SecureRandom();
    private final Map<String, Entry> live = new LinkedHashMap<>();

    public FixTokens(Clock clock, Duration ttl) {
        this.clock = clock;
        this.ttl = ttl;
    }

    /** Sets the lifetime of tokens issued from now on; tokens already issued keep their own. */
    public synchronized void setTtl(Duration ttl) {
        this.ttl = ttl;
    }

    public synchronized String issue(FixTarget t) {
        purgeExpired();
        String token;
        do {
            StringBuilder sb = new StringBuilder(LENGTH);
            for (int i = 0; i < LENGTH; i++) {
                sb.append(ALPHABET.charAt(random.nextInt(ALPHABET.length())));
            }
            token = sb.toString();
        } while (live.containsKey(token));
        live.put(token, new Entry(t, clock.instant().plus(ttl)));
        while (live.size() > MAX_LIVE) {
            Iterator<String> it = live.keySet().iterator();
            it.next();
            it.remove();
        }
        return token;
    }

    public synchronized Optional<FixTarget> peek(String token) {
        Entry e = token == null ? null : live.get(token);
        if (e == null) {
            return Optional.empty();
        }
        if (!e.expires().isAfter(clock.instant())) {
            live.remove(token);
            return Optional.empty();
        }
        return Optional.of(e.target());
    }

    public synchronized Optional<FixTarget> consume(String token) {
        Optional<FixTarget> t = peek(token);
        t.ifPresent(x -> live.remove(token));
        return t;
    }

    public synchronized void purgeExpired() {
        Instant now = clock.instant();
        live.values().removeIf(e -> !e.expires().isAfter(now));
    }
}
