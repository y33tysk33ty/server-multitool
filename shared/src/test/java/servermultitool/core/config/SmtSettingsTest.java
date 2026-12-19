package servermultitool.core.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import servermultitool.core.alert.AlertEvent;
import servermultitool.core.alert.Channel;
import servermultitool.core.alert.ChannelSettings;
import servermultitool.core.alert.DiscordMessage;
import servermultitool.core.alert.Severity;

class SmtSettingsTest {
    private static SmtSettings with(Map<String, String> webhooks, Map<AlertEvent, DiscordMessage> messages,
                                    Map<String, Object> moduleSettings) {
        SmtSettings d = SmtSettings.defaults(Set.of("a"));
        return new SmtSettings(d.fallbackOpLevel(), d.dedupeCooldown(), d.channels(), "Survival", webhooks, "staff",
                d.activityWindow(), d.activityMaxEntries(), d.positionSampleTicks(), d.areaRadiusBlocks(),
                d.reportsMaxCount(), d.reportsMaxAge(), d.moduleEnabled(), moduleSettings, messages);
    }

    @Test
    void toStringShowsWebhookNamesOnly() {
        Map<String, String> hooks = new LinkedHashMap<>();
        hooks.put("staff", "https://discord.com/api/webhooks/1/token-abc");
        hooks.put("logs", "https://discord.com/api/webhooks/2/token-def");
        String s = with(hooks, Map.of(), Map.of()).toString();
        assertFalse(s.contains("token-abc"), s);
        assertFalse(s.contains("discord.com"), s);
        assertTrue(s.contains("webhooks=[staff, logs]"), s);
        assertTrue(s.contains("fallbackOpLevel=2"), s);
    }

    @Test
    void toStringShowsDefaultWebhookNameButNeverALink() {
        SmtSettings d = SmtSettings.defaults(Set.of("a"));
        assertTrue(with(Map.of(), Map.of(), Map.of()).toString().contains("defaultWebhook=staff"));
        SmtSettings pasted = new SmtSettings(d.fallbackOpLevel(), d.dedupeCooldown(), d.channels(), "S", Map.of(),
                "https://discord.com/api/webhooks/9/token-zz", d.activityWindow(), d.activityMaxEntries(),
                d.positionSampleTicks(), d.areaRadiusBlocks(), d.reportsMaxCount(), d.reportsMaxAge(),
                d.moduleEnabled(), Map.of(), Map.of());
        String s = pasted.toString();
        assertFalse(s.contains("token-zz"), s);
        assertFalse(s.contains("discord.com"), s);
        assertTrue(s.contains("defaultWebhook=<looks like a link>"), s);
        assertTrue(d.toString().contains("defaultWebhook=<empty>"), d.toString());
        SmtSettings schemeless = new SmtSettings(d.fallbackOpLevel(), d.dedupeCooldown(), d.channels(), "S",
                Map.of(), "discord.com/api/webhooks/9/token-yy", d.activityWindow(), d.activityMaxEntries(),
                d.positionSampleTicks(), d.areaRadiusBlocks(), d.reportsMaxCount(), d.reportsMaxAge(),
                d.moduleEnabled(), Map.of(), Map.of());
        String s2 = schemeless.toString();
        assertFalse(s2.contains("token-yy"), s2);
        assertTrue(s2.contains("defaultWebhook=<looks like a link>"), s2);
    }

    @Test
    void toStringDoesNotShowMessageParts() {
        DiscordMessage pasted = new DiscordMessage(true, "https://discord.com/api/webhooks/3/token-x", "", "", "");
        String s = with(Map.of(), Map.of(AlertEvent.CRASH, pasted), Map.of()).toString();
        assertFalse(s.contains("token-x"), s);
    }

    @Test
    void discordMessagesCoverEveryEvent() {
        DiscordMessage custom = new DiscordMessage(false, "", "", "T", "");
        SmtSettings s = with(Map.of(), Map.of(AlertEvent.CRASH, custom), Map.of());
        assertEquals(AlertEvent.values().length, s.discordMessages().size());
        assertEquals(custom, s.discordMessages().get(AlertEvent.CRASH));
        assertEquals(DiscordMessage.DEFAULT, s.discordMessages().get(AlertEvent.TEST));
        assertThrows(UnsupportedOperationException.class, () -> s.discordMessages().put(AlertEvent.TEST, custom));
        assertThrows(UnsupportedOperationException.class, () -> s.webhooks().put("x", "y"));
    }

    @Test
    void defaultsHaveSpecifiedValues() {
        SmtSettings d = SmtSettings.defaults(Set.of("a"));
        assertEquals(2, d.fallbackOpLevel());
        assertEquals(Duration.ofSeconds(300), d.dedupeCooldown());
        assertEquals(new ChannelSettings(true, Severity.WARNING, Map.of()), d.channels().get(Channel.IN_GAME));
        assertEquals(new ChannelSettings(true, Severity.WARNING, Map.of()), d.channels().get(Channel.DISCORD));
        assertEquals(new ChannelSettings(true, Severity.INFO, Map.of()), d.channels().get(Channel.LOG));
        assertEquals("", d.serverName());
        assertEquals(Map.of(), d.webhooks());
        assertEquals("", d.defaultWebhook());
        assertEquals(Duration.ofSeconds(300), d.activityWindow());
        assertEquals(20000, d.activityMaxEntries());
        assertEquals(100, d.positionSampleTicks());
        assertEquals(48, d.areaRadiusBlocks());
        assertEquals(200, d.reportsMaxCount());
        assertEquals(Duration.ofDays(30), d.reportsMaxAge());
        assertEquals(Map.of("a", true), d.moduleEnabled());
        assertEquals(AlertEvent.values().length, d.discordMessages().size());
    }

    @Test
    void moduleSettingsWrongTypeThrows() {
        SmtSettings s = with(Map.of(), Map.of(), Map.of("a", "secret-value"));
        assertEquals("secret-value", s.moduleSettings("a", String.class));
        assertThrows(IllegalStateException.class, () -> s.moduleSettings("a", Integer.class));
        assertThrows(IllegalStateException.class, () -> s.moduleSettings("missing", String.class));
        assertTrue(s.toString().contains("moduleSettings=[a]"), s.toString());
        assertFalse(s.toString().contains("secret-value"), s.toString());
    }

    @Test
    void settingsMapsAreUnmodifiableAndComplete() {
        SmtSettings d = SmtSettings.defaults(Set.of("a"));
        assertEquals(Set.of(Channel.values()), d.channels().keySet());
        assertThrows(UnsupportedOperationException.class, () -> d.moduleEnabled().put("z", true));
    }
}
