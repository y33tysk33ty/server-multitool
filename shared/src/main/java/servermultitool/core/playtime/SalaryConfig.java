package servermultitool.core.playtime;

import java.math.BigDecimal;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/** Every {@code periodSeconds} of active play, a player gets the highest amount among their ranks. */
public record SalaryConfig(boolean enabled, long periodSeconds, String payCommand, String message,
                           Map<String, BigDecimal> amounts) {
    public static final long MIN_PERIOD = 60;

    public SalaryConfig {
        amounts = Collections.unmodifiableMap(new LinkedHashMap<>(amounts));
    }

    /** Switched on, and there is a command to pay with. */
    public boolean active() {
        return enabled && !payCommand.isBlank();
    }
}
