package servermultitool.core.config;

import java.time.Duration;
import java.util.Collections;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import servermultitool.core.alert.AlertEvent;
import servermultitool.core.alert.Channel;
import servermultitool.core.alert.ChannelSettings;
import servermultitool.core.alert.DiscordMessage;
import servermultitool.core.alert.DiscordWebhookSink;
import servermultitool.core.alert.Severity;

/**
 * Every setting of every config file. {@code webhooks} maps a webhook name to its (secret) link text;
 * {@code discordMessages} always holds all events (missing ones get {@link DiscordMessage#DEFAULT}).
 */
public record SmtSettings(int fallbackOpLevel, Duration dedupeCooldown, Map<Channel, ChannelSettings> channels,
                          String serverName, Map<String, String> webhooks, String defaultWebhook,
                          Duration activityWindow, int activityMaxEntries,
                          int positionSampleTicks, int areaRadiusBlocks, int reportsMaxCount, Duration reportsMaxAge,
                          Map<String, Boolean> moduleEnabled, Map<String, Object> moduleSettings,
                          Map<AlertEvent, DiscordMessage> discordMessages) {
    public SmtSettings {
        channels = Collections.unmodifiableMap(new EnumMap<>(channels));
        for (Channel c : Channel.values()) {
            if (!channels.containsKey(c)) {
                throw new IllegalArgumentException("missing channel settings: " + c);
            }
        }
        webhooks = Collections.unmodifiableMap(new LinkedHashMap<>(webhooks));
        moduleEnabled = Collections.unmodifiableMap(new LinkedHashMap<>(moduleEnabled));
        moduleSettings = Collections.unmodifiableMap(new LinkedHashMap<>(moduleSettings));
        Map<AlertEvent, DiscordMessage> messages = new EnumMap<>(AlertEvent.class);
        for (AlertEvent e : AlertEvent.values()) {
            messages.put(e, discordMessages.getOrDefault(e, DiscordMessage.DEFAULT));
        }
        discordMessages = Collections.unmodifiableMap(messages);
    }

    /** The parsed settings object of the module with this id; throws if it is missing or of another type. */
    public <T> T moduleSettings(String id, Class<T> type) {
        Object o = moduleSettings.get(id);
        if (!type.isInstance(o)) {
            throw new IllegalStateException("no " + type.getSimpleName() + " settings for module " + id);
        }
        return type.cast(o);
    }

    /**
     * Like the record default, but webhooks show by name only (their links are secret) and Discord messages only
     * as a count (a link pasted into a message field by mistake must not show either).
     */
    @Override
    public String toString() {
        return "SmtSettings[fallbackOpLevel=" + fallbackOpLevel + ", dedupeCooldown=" + dedupeCooldown
                + ", channels=" + channels + ", serverName=" + serverName
                + ", webhooks=" + webhooks.keySet().stream().map(SmtSettings::shownName).toList()
                + ", defaultWebhook=" + shownName(defaultWebhook)
                + ", activityWindow=" + activityWindow + ", activityMaxEntries=" + activityMaxEntries
                + ", positionSampleTicks=" + positionSampleTicks + ", areaRadiusBlocks=" + areaRadiusBlocks
                + ", reportsMaxCount=" + reportsMaxCount + ", reportsMaxAge=" + reportsMaxAge
                + ", moduleEnabled=" + moduleEnabled
                + ", moduleSettings=" + moduleSettings.keySet()
                + ", discordMessages=<" + discordMessages.size() + " events>]";
    }

    /** A webhook name for logs: the name itself, but never something that looks like a (secret) link. */
    private static String shownName(String name) {
        if (name.isEmpty()) {
            return "<empty>";
        }
        return DiscordWebhookSink.looksLikeLink(name) ? "<looks like a link>" : name;
    }

    public static SmtSettings defaults(Set<String> moduleIds) {
        Map<Channel, ChannelSettings> channels = new EnumMap<>(Channel.class);
        channels.put(Channel.IN_GAME, new ChannelSettings(true, Severity.WARNING, Map.of()));
        channels.put(Channel.DISCORD, new ChannelSettings(true, Severity.WARNING, Map.of()));
        channels.put(Channel.LOG, new ChannelSettings(true, Severity.INFO, Map.of()));
        Map<String, Boolean> modules = new LinkedHashMap<>();
        for (String id : moduleIds) {
            modules.put(id, true);
        }
        return new SmtSettings(2, Duration.ofSeconds(300), channels, "", Map.of(), "", Duration.ofSeconds(300),
                20000, 100, 48, 200, Duration.ofDays(30), modules, Map.of(), Map.of());
    }
}
