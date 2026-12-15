package servermultitool.core.alert;

import java.net.URI;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Function;
import servermultitool.core.config.SmtSettings;
import servermultitool.core.text.Texts;

/**
 * The Discord channel: picks each event's message and webhook and hands the finished payload to the sender for that
 * webhook's URL. One sender per distinct URL, so names sharing a URL share one queue (and its rate limit). Built once
 * per start or reload; its warnings name events and webhook names, never a URL.
 */
public final class DiscordRouter implements AlertSink {
    /** What {@link #sendTest} did. */
    public enum TestOutcome { SENT, DISCORD_OFF, EVENT_OFF, NO_WEBHOOK }

    /** The warning for a webhook name that looks like a link (the name itself is never shown). */
    public static final String LINK_AS_NAME =
            "a webhook name looks like a link; put the name first and the link after the colon";

    private final SmtSettings settings;
    private final Texts texts;
    private final List<DiscordWebhookSink> senders;
    /** The sender each event goes to; an event with no entry goes nowhere. */
    private final Map<AlertEvent, DiscordWebhookSink> eventSender = new EnumMap<>(AlertEvent.class);
    /** Where an alert without an event goes; null when the default webhook does not resolve. */
    private final DiscordWebhookSink defaultSender;
    private final Set<DiscordWebhookSink> keepOpen = Collections.newSetFromMap(new IdentityHashMap<>());

    public DiscordRouter(SmtSettings s, Texts t, List<DiscordWebhookSink> reusable,
                         Function<URI, DiscordWebhookSink> factory, Consumer<String> warn) {
        this.settings = s;
        this.texts = t;
        Map<URI, DiscordWebhookSink> byUrl = new LinkedHashMap<>();
        Map<String, DiscordWebhookSink> byName = new HashMap<>();
        for (Map.Entry<String, String> e : s.webhooks().entrySet()) {
            Optional<URI> url = DiscordWebhookSink.parseUrl(e.getValue());
            if (url.isEmpty()) {
                // a name and link swapped round puts the (secret) link in the name: never echo such a name
                warn.accept(DiscordWebhookSink.looksLikeLink(e.getKey()) ? LINK_AS_NAME
                        : "webhook \"" + e.getKey() + "\" in config.json is not a valid Discord link");
                continue;
            }
            DiscordWebhookSink sender = byUrl.computeIfAbsent(url.get(), u -> reuseOrCreate(u, reusable, factory));
            byName.put(e.getKey(), sender);
        }
        this.senders = List.copyOf(byUrl.values());
        String defaultName = name(s.defaultWebhook());
        this.defaultSender = byName.get(defaultName);
        // a configured name is always valid; only an unmatched value is checked for a pasted link (never echoed)
        boolean unmatched = !defaultName.isEmpty() && !s.webhooks().containsKey(defaultName);
        if (unmatched && DiscordWebhookSink.looksLikeLink(defaultName)) {
            warn.accept("defaultWebhook looks like a link; put links in config.json webhooks and use its name here");
        } else if (unmatched) {
            warn.accept("defaultWebhook \"" + defaultName + "\" not found in config.json webhooks; events without "
                    + "their own webhook will not be sent to Discord");
        }

        for (AlertEvent event : AlertEvent.values()) {
            DiscordMessage m = s.discordMessages().get(event);
            String wanted = name(m.webhook());
            DiscordWebhookSink sender = defaultSender;
            if (!wanted.isEmpty()) {
                if (s.webhooks().containsKey(wanted)) {
                    if (byName.containsKey(wanted)) {
                        sender = byName.get(wanted); // else its link is invalid (warned above): use the default
                    }
                } else if (DiscordWebhookSink.looksLikeLink(wanted)) {
                    warn.accept(event.id() + ": the webhook setting looks like a link; put links in config.json "
                            + "webhooks and use their name here");
                } else {
                    warn.accept(event.id() + ": webhook \"" + wanted + "\" not found in config.json; using "
                            + "defaultWebhook");
                }
            }
            if (sender != null) {
                eventSender.put(event, sender);
            }
            Set<String> unknown = DiscordMessages.unknownPlaceholders(m, event);
            if (!unknown.isEmpty()) {
                List<String> shown = new ArrayList<>();
                unknown.forEach(u -> shown.add("{" + u + "}"));
                warn.accept(event.id() + ": unknown placeholders " + String.join(", ", shown));
            }
        }
    }

    private static DiscordWebhookSink reuseOrCreate(URI url, List<DiscordWebhookSink> reusable,
                                                    Function<URI, DiscordWebhookSink> factory) {
        for (DiscordWebhookSink old : reusable) {
            if (old.sendsTo(url)) {
                return old;
            }
        }
        return factory.apply(url);
    }

    private static String name(String raw) {
        return raw == null ? "" : raw.trim();
    }

    @Override
    public Channel channel() {
        return Channel.DISCORD;
    }

    /** Runs after the Discord channel filter: honours the event's on/off, then sends to its webhook (if any). */
    @Override
    public void deliver(Alert a) {
        DiscordMessage m = message(a);
        if (!m.enabled()) {
            return;
        }
        DiscordWebhookSink sender = senderFor(a);
        if (sender != null) {
            sender.enqueue(payload(a, m));
        }
    }

    /**
     * Sends a test alert past dedupe and the severity filter, but still honouring the Discord switch, the event's
     * on/off and its webhook. Sends nothing unless the outcome is {@link TestOutcome#SENT}.
     */
    public TestOutcome sendTest(Alert a, boolean discordChannelEnabled) {
        if (!discordChannelEnabled) {
            return TestOutcome.DISCORD_OFF;
        }
        DiscordMessage m = message(a);
        if (!m.enabled()) {
            return TestOutcome.EVENT_OFF;
        }
        DiscordWebhookSink sender = senderFor(a);
        if (sender == null) {
            return TestOutcome.NO_WEBHOOK;
        }
        DiscordTemplate.Rendered r = DiscordTemplate.render(a, m, settings.serverName(), texts);
        // an owner's own title would hide that this is only a test: always lead with the test wording
        String prefix = texts.get("cmd.alerttest.titlePrefix");
        String title = r.title().startsWith(prefix) ? r.title()
                : DiscordPayload.truncate(prefix + r.title(), DiscordTemplate.TITLE_MAX);
        sender.enqueue(DiscordPayload.build(a, new DiscordTemplate.Rendered(r.content(), title, r.description(),
                r.userIds(), r.roleIds(), r.everyone()), texts));
        return TestOutcome.SENT;
    }

    private DiscordMessage message(Alert a) {
        return a.event().map(e -> settings.discordMessages().get(e)).orElse(DiscordMessage.DEFAULT);
    }

    private DiscordWebhookSink senderFor(Alert a) {
        return a.event().isPresent() ? eventSender.get(a.event().get()) : defaultSender;
    }

    private String payload(Alert a, DiscordMessage m) {
        return DiscordPayload.build(a, DiscordTemplate.render(a, m, settings.serverName(), texts), texts);
    }

    /** The senders in use, so the next build can reuse those whose URL did not change. */
    public List<DiscordWebhookSink> senders() {
        return senders;
    }

    /** Marks senders a newer router took over, so {@link #close} leaves them (and their queues) running. */
    public void keepOpen(Collection<DiscordWebhookSink> takenOver) {
        synchronized (keepOpen) {
            keepOpen.addAll(takenOver);
        }
    }

    /** Waits for every sender to empty its queue, all within one shared limit. */
    @Override
    public boolean flush(Duration limit) {
        long deadline = System.nanoTime() + Math.max(0, limit.toNanos());
        boolean allDone = true;
        for (DiscordWebhookSink sender : senders) {
            long left = Math.max(0, deadline - System.nanoTime());
            if (!sender.flush(Duration.ofNanos(left))) {
                allDone = false;
            }
        }
        return allDone;
    }

    /** Closes every sender no newer router took over. */
    @Override
    public void close() {
        List<DiscordWebhookSink> toClose = new ArrayList<>();
        synchronized (keepOpen) {
            for (DiscordWebhookSink sender : senders) {
                if (!keepOpen.contains(sender)) {
                    toClose.add(sender);
                }
            }
        }
        toClose.forEach(DiscordWebhookSink::close);
    }
}
