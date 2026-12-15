package servermultitool.core.alert;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import servermultitool.core.text.Texts;

class DiscordTemplateTest {
    private final Texts texts = Texts.loadDefault();

    private Alert alert(String body, List<SuggestedFix> fixes, Map<String, String> values) {
        return new Alert("crash_detective", Severity.WARNING, "Crash title", body, Optional.empty(), fixes,
                Optional.empty(), "k", Optional.of(AlertEvent.CRASH), values);
    }

    private DiscordMessage msg(String ping, String title, String text) {
        return new DiscordMessage(true, "", ping, title, text);
    }

    private DiscordTemplate.Rendered render(Alert a, DiscordMessage m) {
        return DiscordTemplate.render(a, m, "Survival", texts);
    }

    @Test
    void defaultMessageMatches003Output() {
        Alert a = new Alert("lag", Severity.WARNING, "Lag", "Too many items", Optional.empty(),
                List.of(), Optional.empty(), "k");
        String expected = "{\"username\":\"Server MultiTool\",\"allowed_mentions\":{\"parse\":[]},"
                + "\"embeds\":[{\"title\":\"Lag\",\"description\":\"Too many items\",\"color\":15844367,"
                + "\"fields\":[],\"footer\":{\"text\":\"Server MultiTool · lag\"}}]}";
        assertEquals(expected, DiscordPayload.build(a, texts));
        assertEquals(expected, DiscordPayload.build(a,
                DiscordTemplate.render(a, DiscordMessage.DEFAULT, "", texts), texts));
    }

    @Test
    void customTextFillsPlaceholders() {
        DiscordTemplate.Rendered r = render(alert("b", List.of(), Map.of("mod", "Create")),
                msg("", "", "{server}: {mod} broke"));
        assertEquals("Survival: Create broke", r.description());
    }

    @Test
    void valuesAreLiteral() {
        DiscordTemplate.Rendered r = render(alert("b", List.of(), Map.of("mod", "{details} $1 \\")),
                msg("", "", "[{mod}]"));
        assertEquals("[{details} $1 \\]", r.description());
    }

    @Test
    void unknownPlaceholderLeftAsTyped() {
        DiscordTemplate.Rendered r = render(alert("b", List.of(), Map.of()), msg("", "", "{nope} and {percent}"));
        assertEquals("{nope} and {percent}", r.description());
    }

    @Test
    void missingValueBecomesEmpty() {
        DiscordTemplate.Rendered r = render(alert("b", List.of(), Map.of()), msg("", "", "mod=[{mod}]"));
        assertEquals("mod=[]", r.description());
    }

    @Test
    void fixesAppendedWhenTextOmitsThem() {
        Alert a = alert("b", List.of(new SuggestedFix("clear items")), Map.of());
        String fixLine = texts.get("alert.fix", "clear items");
        assertEquals("hello\n\n" + fixLine, render(a, msg("", "", "hello")).description());
        assertEquals("hello " + fixLine, render(a, msg("", "", "hello {fixes}")).description());
        assertEquals("b\n\n" + fixLine, render(a, msg("", "", "")).description());
    }

    @Test
    void fixesNotDuplicatedWithDetails() {
        Alert a = alert("b", List.of(new SuggestedFix("clear items")), Map.of());
        String fixLine = texts.get("alert.fix", "clear items");
        String d = render(a, msg("", "", "x {details}")).description();
        assertEquals("x b\n\n" + fixLine, d);
        assertEquals(d.indexOf(fixLine), d.lastIndexOf(fixLine));
    }

    @Test
    void titleAndServerAndBlankTitle() {
        Alert a = alert("b", List.of(), Map.of());
        assertEquals("Crash title", render(a, msg("", "", "")).title());
        assertEquals("Survival: Crash title", render(a, msg("", "{server}: {title}", "")).title());
    }

    @Test
    void onlyPingLineMentionsAllowed() {
        DiscordTemplate.Rendered r = render(alert("b", List.of(), Map.of()),
                msg("<@&456>", "", "<@&123> hi"));
        assertEquals(List.of("456"), r.roleIds());
        assertEquals("<@&456>", r.content());
    }

    @Test
    void userMentionsBothForms() {
        DiscordTemplate.Rendered r = render(alert("b", List.of(), Map.of()), msg("<@1> <@!2> <@1>", "", ""));
        assertEquals(List.of("1", "2"), r.userIds());
    }

    @Test
    void malformedMentionPingsNobody() {
        DiscordTemplate.Rendered r = render(alert("b", List.of(), Map.of()), msg("<@&abc> <@x>", "", ""));
        assertTrue(r.roleIds().isEmpty());
        assertTrue(r.userIds().isEmpty());
        assertFalse(r.everyone());
    }

    @Test
    void placeholderValueCannotAddMention() {
        DiscordTemplate.Rendered r = render(alert("b", List.of(), Map.of("mod", "<@&999>")), msg("{mod}", "", ""));
        assertTrue(r.roleIds().isEmpty());
        assertEquals("<@&999>", r.content());
    }

    @Test
    void everyoneOnlyFromPing() {
        Alert a = alert("@everyone", List.of(), Map.of("mod", "@everyone"));
        assertFalse(render(a, msg("", "", "@everyone @here {mod}")).everyone());
        assertTrue(render(a, msg("@everyone", "", "")).everyone());
        assertTrue(render(a, msg("hey @here", "", "")).everyone());
    }

    @Test
    void everyoneInsideValueInPingLineIsNeutralised() {
        Alert a = alert("b", List.of(), Map.of("mod", "@everyone and @here"));
        DiscordTemplate.Rendered r = render(a, msg("@here {mod}", "", ""));
        assertTrue(r.everyone());
        assertEquals("@here @​everyone and @​here", r.content());
        assertTrue(r.content().startsWith("@here "));
    }

    @Test
    void eventlessAlertKnowsOnlyCommonPlaceholders() {
        Alert a = new Alert("core", Severity.WARNING, "T", "body", Optional.empty(), List.of(),
                Optional.empty(), "k");
        DiscordTemplate.Rendered r = render(a, msg("", "", "{details}|{fixes}|{title}|{server}|{mod}|{report}"));
        assertEquals("body||T|Survival|{mod}|{report}", r.description());
    }

    @Test
    void clipsToDiscordLimits() {
        Alert a = alert("b", List.of(), Map.of());
        List<String> ids = new ArrayList<>();
        for (int i = 0; i < 150; i++) {
            ids.add("<@" + (1000 + i) + ">");
        }
        DiscordTemplate.Rendered r = render(a, msg("p".repeat(2500), "t".repeat(300), "d".repeat(5000)));
        assertEquals(2000, r.content().length());
        assertEquals(256, r.title().length());
        assertEquals(4096, r.description().length());
        assertTrue(r.content().endsWith("…") && r.title().endsWith("…") && r.description().endsWith("…"));
        assertEquals(100, render(a, msg(String.join(" ", ids), "", "")).userIds().size());
    }
}
