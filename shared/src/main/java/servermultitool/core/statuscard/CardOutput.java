package servermultitool.core.statuscard;

import java.net.URI;
import java.time.Duration;

/** Where finished cards go. */
public interface CardOutput {
    /** Shows this card; returns at once. Skipped while another one is being sent. */
    void update(URI webhook, String json);

    /** Shows the last card, waiting at most {@code limit}. Nothing is sent after it. */
    void finish(URI webhook, String json, Duration limit);
}
