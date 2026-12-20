package servermultitool.core.statuscard;

import java.net.URI;
import java.time.ZoneId;
import java.util.Optional;

/** Everything in {@code status-card.json}. The webhook link is a secret and never part of {@link #toString()}. */
public record CardSettings(Optional<URI> webhook, String address, int refreshSeconds, ZoneId timeZone,
                           int maxPlayerNames, CardLook online, CardLook offline) {
    public static final CardSettings DEFAULTS = new CardSettings(Optional.empty(), "", 60, ZoneId.systemDefault(), 20,
            CardLook.ONLINE, CardLook.OFFLINE);

    @Override
    public String toString() {
        return "CardSettings[webhook=" + (webhook.isPresent() ? "<set>" : "<none>") + ", refreshSeconds="
                + refreshSeconds + ", timeZone=" + timeZone + "]";
    }
}
