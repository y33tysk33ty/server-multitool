package servermultitool.core.alert;

import com.google.gson.JsonElement;
import com.google.gson.JsonParser;
import java.net.http.HttpResponse;
import java.time.Duration;

/** How long Discord asks to wait when it says "slow down" (HTTP 429). */
public final class RetryAfter {
    /** Used when the answer does not say. */
    static final Duration UNKNOWN = Duration.ofSeconds(2);

    private RetryAfter() {
    }

    /** Never more than {@code max}. */
    public static Duration of(HttpResponse<String> response, Duration max) {
        Double seconds = parseSeconds(response.headers().firstValue("Retry-After").orElse(null));
        if (seconds == null) {
            try {
                JsonElement e = JsonParser.parseString(response.body()).getAsJsonObject().get("retry_after");
                if (e != null) {
                    seconds = e.getAsDouble();
                }
            } catch (RuntimeException ignored) {
                // body is not the JSON we expected
            }
        }
        if (seconds == null || seconds < 0) {
            return UNKNOWN;
        }
        Duration d = Duration.ofMillis((long) Math.ceil(seconds * 1000));
        return d.compareTo(max) > 0 ? max : d;
    }

    private static Double parseSeconds(String s) {
        if (s == null) {
            return null;
        }
        try {
            return Double.parseDouble(s.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
