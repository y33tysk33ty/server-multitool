package servermultitool.core.statuscard;

import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Supplier;
import servermultitool.core.text.Texts;

/**
 * Decides when the card is updated and what is on it, and counts today's numbers. Everything runs on the server thread,
 * except {@link #offline()}, which a crash may call from another thread while the server hangs, and
 * {@link #remember}: so the lock is only held for quick work, never while asking the game or sending.
 */
public final class StatusCard {
    private static final Duration LAST_CARD_LIMIT = Duration.ofSeconds(3);

    private final CardOutput output;
    private final Clock clock;
    private final Texts texts;
    private final Consumer<String> warn;

    // guarded by this
    private final CardState state;
    private CardSettings settings;
    private CardFacts lastFacts;
    private List<UUID> lastOnline = List.of();
    private boolean ended;
    private boolean saidNoWebhook;
    private boolean saidNothingToShow;

    // server thread only
    private boolean saidError;
    private LocalDate checkedDay;
    private volatile Instant next = Instant.MIN;

    public StatusCard(CardSettings settings, CardState state, CardOutput output, Clock clock, Texts texts,
                      Consumer<String> warn) {
        this.settings = settings;
        this.state = state;
        this.output = output;
        this.clock = clock;
        this.texts = texts;
        this.warn = warn;
    }

    /** One server tick. Asks for the facts only when a refresh is due; true when there was one. */
    public boolean tick(Supplier<CardFacts> facts, Supplier<List<UUID>> online) {
        Instant now = clock.instant();
        Instant due = next;
        Duration refresh;
        LocalDate today;
        synchronized (this) {
            if (ended) {
                return false;
            }
            refresh = Duration.ofSeconds(settings.refreshSeconds());
            today = LocalDate.ofInstant(now, settings.timeZone());
        }
        // longer than a whole refresh to go: the computer's clock was set back
        boolean waiting = now.isBefore(due) && !now.isBefore(due.minus(refresh));
        if (waiting && today.equals(checkedDay)) { // at midnight the counting starts over right away
            return false;
        }
        checkedDay = today;
        next = now.plus(refresh);
        CardFacts f;
        List<UUID> ids;
        try {
            f = facts.get();
            ids = online.get();
        } catch (RuntimeException | LinkageError e) {
            if (!saidError) {
                saidError = true;
                warn.accept(texts.get("statuscard.log.error", "reading the server", e.getClass().getSimpleName()));
            }
            return false;
        }
        Optional<String> json;
        URI webhook;
        synchronized (this) {
            if (ended) {
                return false;
            }
            lastFacts = f;
            lastOnline = ids;
            state.stats.rollTo(LocalDate.ofInstant(now, settings.timeZone()), ids);
            state.stats.online(f.players());
            webhook = settings.webhook().orElse(null);
            json = webhook == null ? Optional.empty()
                    : card(settings.online(), CardValues.online(f, state.stats, now, settings.maxPlayerNames()), now);
            if (webhook == null && !saidNoWebhook) {
                saidNoWebhook = true;
                warn.accept(texts.get("statuscard.log.noWebhook"));
            }
        }
        json.ifPresent(j -> output.update(webhook, j));
        return true;
    }

    public synchronized void chat() {
        state.stats.chat();
    }

    public synchronized void joined(UUID player, int onlineNow) {
        state.stats.joined(player, onlineNow);
    }

    /** The next tick shows the new settings. */
    public synchronized void settings(CardSettings s) {
        settings = s;
        saidNoWebhook = false;
        saidNothingToShow = false;
        next = Instant.MIN;
    }

    /** The server stops or crashed: shows the offline look, waiting at most 3 seconds, and nothing after it. */
    public void offline() {
        Optional<String> json;
        URI webhook;
        synchronized (this) {
            if (ended) {
                return;
            }
            ended = true;
            webhook = settings.webhook().orElse(null);
            if (webhook == null || lastFacts == null) {
                return;
            }
            Instant now = clock.instant();
            state.stats.rollTo(LocalDate.ofInstant(now, settings.timeZone()), lastOnline);
            json = card(settings.offline(), CardValues.offline(lastFacts, state.stats, now), now);
        }
        json.ifPresent(j -> output.finish(webhook, j, LAST_CARD_LIMIT));
    }

    /** A new card was posted. */
    public synchronized void remember(String webhookId, String messageId) {
        state.webhookId = webhookId;
        state.messageId = messageId;
    }

    /** What to save. */
    public synchronized String snapshot() {
        return state.toJson();
    }

    /** Holding the lock. */
    private Optional<String> card(CardLook look, Map<String, String> values, Instant now) {
        Optional<String> json = CardPayload.json(CardTemplate.fill(look, values), now);
        if (json.isEmpty() && !saidNothingToShow) {
            saidNothingToShow = true;
            warn.accept(texts.get("statuscard.log.nothingToShow"));
        }
        return json;
    }
}
