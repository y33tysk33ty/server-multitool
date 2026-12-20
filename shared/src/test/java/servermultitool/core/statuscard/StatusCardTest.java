package servermultitool.core.statuscard;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.URI;
import java.nio.file.Path;
import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import servermultitool.core.text.Texts;
import servermultitool.testutil.TestClock;

class StatusCardTest {
    static final URI LINK = URI.create("https://discord.com/api/webhooks/123/SecretToken");
    final UUID alice = UUID.randomUUID();

    final TestClock clock = new TestClock(); // 2026-01-01T00:00Z
    final List<String> sent = new ArrayList<>();
    final List<String> warnings = new ArrayList<>();
    final CardOutput output = new CardOutput() {
        @Override
        public void update(URI webhook, String json) {
            sent.add("update " + json);
        }

        @Override
        public void finish(URI webhook, String json, Duration limit) {
            assertTrue(limit.compareTo(Duration.ofSeconds(3)) <= 0);
            sent.add("finish " + json);
        }
    };
    int factsAsked;
    List<UUID> online = List.of();

    static CardSettings settings(Optional<URI> link, int refresh, ZoneId zone) {
        return new CardSettings(link, "", refresh, zone, 20, CardLook.ONLINE, CardLook.OFFLINE);
    }

    StatusCard card(CardSettings s) {
        CardState state = CardState.load(Path.of("no-such-file.json"), LocalDate.ofInstant(clock.instant(), s.timeZone()));
        return new StatusCard(s, state, output, clock, Texts.loadDefault(), warnings::add);
    }

    StatusCard card() {
        return card(settings(Optional.of(LINK), 60, ZoneOffset.UTC));
    }

    void tick(StatusCard c) {
        c.tick(() -> {
            factsAsked++;
            return CardValuesTest.facts();
        }, () -> online);
    }

    @Test
    void firstTickSendsTheOnlineLook() {
        tick(card());
        assertEquals(1, sent.size());
        assertTrue(sent.get(0).startsWith("update ") && sent.get(0).contains("🟢 Online"), sent.get(0));
    }

    @Test
    void refreshFollowsTheSetting() {
        StatusCard c = card();
        tick(c);
        clock.advance(Duration.ofSeconds(59));
        tick(c);
        assertEquals(1, sent.size());
        assertEquals(1, factsAsked, "the game is only asked when a refresh is due");
        clock.advance(Duration.ofSeconds(1));
        tick(c);
        assertEquals(2, sent.size());
    }

    @Test
    void aClockSetBackDoesNotStopTheCard() {
        StatusCard c = card();
        tick(c);
        clock.advance(Duration.ofHours(-2));
        tick(c);
        assertEquals(2, sent.size());
    }

    @Test
    void newSettingsShowAtOnce() {
        StatusCard c = card();
        tick(c);
        CardLook look = CardTemplateTest.lines("TPS: {TPS}");
        c.settings(new CardSettings(Optional.of(LINK), "", 60, ZoneOffset.UTC, 20, look, look));
        tick(c);
        assertTrue(sent.get(1).contains("TPS: 20"), sent.toString());
    }

    @Test
    void noWebhookWarnsOnceAndSendsNothing() {
        StatusCard c = card(settings(Optional.empty(), 60, ZoneOffset.UTC));
        for (int i = 0; i < 3; i++) {
            tick(c);
            clock.advance(Duration.ofSeconds(60));
        }
        c.offline();
        assertTrue(sent.isEmpty(), sent.toString());
        assertEquals(1, warnings.size(), warnings.toString());
        assertTrue(warnings.get(0).contains("status-card.json"), warnings.get(0));
    }

    @Test
    void emptyLookSendsNothing() {
        CardLook none = CardTemplateTest.lines();
        StatusCard c = card(new CardSettings(Optional.of(LINK), "", 60, ZoneOffset.UTC, 20, none, CardLook.OFFLINE));
        tick(c);
        assertTrue(sent.isEmpty(), sent.toString());
        assertEquals(1, warnings.size(), warnings.toString());
        c.offline();
        assertEquals(1, sent.size());
    }

    @Test
    void chatAndJoinsAreCounted() {
        StatusCard c = card();
        c.chat();
        c.chat();
        c.joined(alice, 1);
        tick(c);
        assertTrue(sent.get(0).contains("2 chat messages · 1 player · peak 3 online"), sent.get(0));
    }

    @Test
    void midnightStartsANewDay() {
        StatusCard c = card(settings(Optional.of(LINK), 60, ZoneId.of("America/New_York"))); // there it is 19:00
        c.chat();
        c.joined(UUID.randomUUID(), 5);
        clock.advance(Duration.ofHours(4));
        tick(c);
        assertTrue(sent.get(0).contains("1 chat message · 1 player · peak 5 online"), sent.get(0));
        online = List.of(alice, UUID.randomUUID(), UUID.randomUUID());
        clock.advance(Duration.ofHours(1));
        tick(c);
        assertTrue(sent.get(1).contains("0 chat messages · 3 players · peak 3 online"), sent.get(1));
    }

    @Test
    void midnightCountsAlsoBetweenTwoRefreshes() {
        clock.advance(Duration.ofHours(23));
        StatusCard c = card(settings(Optional.of(LINK), 3600 * 2, ZoneOffset.UTC));
        c.chat();
        tick(c);
        clock.advance(Duration.ofMinutes(61));
        tick(c); // 00:01, long before the next refresh
        c.chat();
        c.chat();
        c.offline();
        assertTrue(sent.get(sent.size() - 1).contains("2 chat messages · 0 players"), sent.toString());
    }

    @Test
    void stopAfterMidnightShowsTheNewDay() {
        StatusCard c = card();
        c.chat();
        tick(c);
        clock.advance(Duration.ofHours(24)); // the server hung over midnight
        c.offline();
        assertTrue(sent.get(1).contains("0 chat messages"), sent.get(1));
    }

    @Test
    void changedTimeZoneIsUsed() {
        StatusCard c = card();
        c.settings(settings(Optional.of(LINK), 60, ZoneId.of("America/New_York")));
        tick(c);
        assertTrue(c.snapshot().contains("2025-12-31"), c.snapshot());
    }

    @Test
    void offlineIsSentOnceAndEndsIt() {
        StatusCard c = card();
        tick(c);
        c.offline();
        c.offline();
        clock.advance(Duration.ofSeconds(60));
        tick(c);
        assertEquals(2, sent.size(), sent.toString());
        assertTrue(sent.get(1).startsWith("finish ") && sent.get(1).contains("🔴 Offline"), sent.get(1));
        assertFalse(sent.get(1).contains("Server Uptime"), sent.get(1));
        assertTrue(sent.get(1).contains("My Server"), sent.get(1));
    }

    @Test
    void offlineBeforeTheFirstTickSendsNothing() {
        StatusCard c = card();
        c.offline();
        tick(c);
        assertTrue(sent.isEmpty(), sent.toString());
        assertTrue(warnings.isEmpty(), warnings.toString());
    }

    @Test
    void brokenFactsDoNotThrow() {
        StatusCard c = card();
        for (int i = 0; i < 2; i++) {
            c.tick(() -> {
                throw new IllegalStateException("SecretToken");
            }, () -> online);
            clock.advance(Duration.ofSeconds(60));
        }
        assertEquals(1, warnings.size(), warnings.toString());
        assertFalse(warnings.get(0).contains("SecretToken"), warnings.get(0));
        tick(c);
        assertEquals(1, sent.size());
    }

    @Test
    void newCardIsRemembered() {
        StatusCard c = card();
        c.remember("123", "999");
        assertTrue(c.snapshot().contains("\"messageId\":\"999\"") && c.snapshot().contains("\"webhookId\":\"123\""), c.snapshot());
    }
}
