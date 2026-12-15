package servermultitool.core.alert;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.electronwill.nightconfig.core.CommentedConfig;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import servermultitool.core.config.SectionReader;

class DiscordMessagesTest {
    private final List<String> warnings = new ArrayList<>();
    private final CommentedConfig config = CommentedConfig.inMemory();

    private SectionReader reader() {
        return new SectionReader(config, "", warnings::add);
    }

    @Test
    void defaultsWhenMissingAndCommentsWritten() {
        Map<AlertEvent, DiscordMessage> m = DiscordMessages.read(reader(), List.of(AlertEvent.values()));
        assertEquals(AlertEvent.values().length, m.size());
        for (AlertEvent e : AlertEvent.values()) {
            assertEquals(DiscordMessage.DEFAULT, m.get(e));
            for (String k : List.of("enabled", "webhook", "ping", "title", "text")) {
                assertTrue(config.contains("discordMessages." + e.id() + "." + k), e.id() + "." + k);
            }
        }
        String text = config.getComment(List.of("discordMessages", "crash", "text"));
        assertNotNull(text);
        assertTrue(text.contains("{mod}") && text.contains("{details}"), text);
        String ping = config.getComment(List.of("discordMessages", "crash", "ping"));
        assertTrue(ping.contains("<@&ROLE_ID>") && ping.contains("Copy ID"), ping);
        assertTrue(config.getComment(List.of("discordMessages", "crash", "webhook")).contains("defaultWebhook"));
        assertTrue(warnings.isEmpty());
    }

    @Test
    void readsOwnerValues() {
        config.set(List.of("discordMessages", "frozen", "enabled"), false);
        config.set(List.of("discordMessages", "frozen", "webhook"), "staff");
        config.set(List.of("discordMessages", "frozen", "ping"), "<@&1>");
        config.set(List.of("discordMessages", "frozen", "title"), "Frozen {seconds}s");
        config.set(List.of("discordMessages", "frozen", "text"), "{player} {details}");
        DiscordMessage m = DiscordMessages.read(reader(), List.of(AlertEvent.FROZEN)).get(AlertEvent.FROZEN);
        assertEquals(new DiscordMessage(false, "staff", "<@&1>", "Frozen {seconds}s", "{player} {details}"), m);
    }

    @Test
    void wrongTypeFallsBackPerKey() {
        config.set(List.of("discordMessages", "crash", "enabled"), "yes");
        config.set(List.of("discordMessages", "crash", "title"), 5);
        config.set(List.of("discordMessages", "crash", "text"), "kept");
        DiscordMessage m = DiscordMessages.read(reader(), List.of(AlertEvent.CRASH)).get(AlertEvent.CRASH);
        assertEquals(new DiscordMessage(true, "", "", "", "kept"), m);
        assertEquals(2, warnings.size());
    }

    @Test
    void unknownPlaceholdersFound() {
        DiscordMessage m = new DiscordMessage(true, "", "{player}", "{title}", "{mod} {nope}");
        assertEquals(Set.of("mod", "nope"), DiscordMessages.unknownPlaceholders(m, AlertEvent.FROZEN));
        assertTrue(DiscordMessages.unknownPlaceholders(DiscordMessage.DEFAULT, AlertEvent.FROZEN).isEmpty());
    }

    @Test
    void everyEventHasUniqueIdAndSamplesForAllPlaceholders() {
        Set<String> ids = new HashSet<>();
        for (AlertEvent e : AlertEvent.values()) {
            assertTrue(ids.add(e.id()), e.id());
            assertEquals(e, AlertEvent.byId(e.id()).orElseThrow());
            assertEquals(new HashSet<>(e.placeholders()), e.sampleValues().keySet());
            e.sampleValues().values().forEach(v -> assertNotNull(v));
            assertTrue(AlertEvent.forModule(e.moduleId()).contains(e));
        }
        assertFalse(AlertEvent.byId("nope").isPresent());
        assertEquals(1, AlertEvent.forModule("core").size());
        assertEquals(12, AlertEvent.forModule("crash_detective").size());
        assertEquals(4, AlertEvent.forModule("lag_detective").size());
    }
}
