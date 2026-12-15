package servermultitool.core.alert;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Function;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import servermultitool.core.config.SmtSettings;
import servermultitool.core.text.Texts;

class DiscordRouterTest {
    private final Texts texts = Texts.loadDefault();
    private final List<String> warnings = new CopyOnWriteArrayList<>();
    /** Every request the fake Discord got, as "path body". */
    private final List<String> received = new CopyOnWriteArrayList<>();
    private final List<DiscordWebhookSink> created = new CopyOnWriteArrayList<>();
    private final List<DiscordRouter> routers = new ArrayList<>();
    private HttpServer server;
    private ExecutorService exec;

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        exec = Executors.newCachedThreadPool(r -> {
            Thread t = new Thread(r);
            t.setDaemon(true);
            return t;
        });
        server.setExecutor(exec);
        server.createContext("/", ex -> {
            received.add(ex.getRequestURI().getPath() + " "
                    + new String(ex.getRequestBody().readAllBytes(), java.nio.charset.StandardCharsets.UTF_8));
            ex.sendResponseHeaders(204, -1);
            ex.close();
        });
        server.start();
    }

    @AfterEach
    void stop() {
        routers.forEach(DiscordRouter::close);
        created.forEach(DiscordWebhookSink::close);
        server.stop(0);
        exec.shutdownNow();
    }

    private String link(String path) {
        return "http://127.0.0.1:" + server.getAddress().getPort() + "/" + path;
    }

    private final Function<URI, DiscordWebhookSink> factory = url -> {
        DiscordWebhookSink s = new DiscordWebhookSink(url, HttpClient.newHttpClient(), warnings::add, 50, 1,
                d -> { });
        created.add(s);
        return s;
    };

    private static SmtSettings settings(Map<String, String> webhooks, String defaultWebhook,
                                        Map<AlertEvent, DiscordMessage> messages) {
        SmtSettings d = SmtSettings.defaults(Set.of());
        return new SmtSettings(d.fallbackOpLevel(), d.dedupeCooldown(), d.channels(), "Survival", webhooks,
                defaultWebhook, d.activityWindow(), d.activityMaxEntries(), d.positionSampleTicks(),
                d.areaRadiusBlocks(), d.reportsMaxCount(), d.reportsMaxAge(), d.moduleEnabled(), d.moduleSettings(),
                messages);
    }

    private DiscordRouter router(SmtSettings s, List<DiscordWebhookSink> reusable) {
        DiscordRouter r = new DiscordRouter(s, texts, reusable, factory, warnings::add);
        routers.add(r);
        return r;
    }

    private DiscordRouter router(SmtSettings s) {
        return router(s, List.of());
    }

    private static DiscordMessage on(String webhook) {
        return new DiscordMessage(true, webhook, "", "", "");
    }

    private static Alert alert(AlertEvent e, Severity sev) {
        return new Alert(e.moduleId(), sev, "Title " + e.id(), "body", Optional.empty(), List.of(),
                Optional.empty(), "k" + e.id(), Optional.of(e), Map.of());
    }

    private static Alert alert(AlertEvent e) {
        return alert(e, Severity.WARNING);
    }

    private String expected(SmtSettings s, Alert a) {
        DiscordMessage m = a.event().map(e -> s.discordMessages().get(e)).orElse(DiscordMessage.DEFAULT);
        return DiscordPayload.build(a, DiscordTemplate.render(a, m, s.serverName(), texts), texts);
    }

    private static Map<String, String> hooks(String... nameLink) {
        Map<String, String> m = new LinkedHashMap<>();
        for (int i = 0; i < nameLink.length; i += 2) {
            m.put(nameLink[i], nameLink[i + 1]);
        }
        return m;
    }

    @Test
    void routesToEventWebhook() {
        SmtSettings s = settings(hooks("main", link("main"), "staff", link("staff")), "main",
                Map.of(AlertEvent.CRASH, on("staff")));
        DiscordRouter r = router(s);
        Alert a = alert(AlertEvent.CRASH);
        r.deliver(a);
        assertTrue(r.flush(Duration.ofSeconds(5)));
        assertEquals(List.of("/staff " + expected(s, a)), received);
        assertTrue(warnings.isEmpty(), warnings.toString());
    }

    @Test
    void fallsBackToDefault() {
        SmtSettings s = settings(hooks("main", link("main"), "staff", link("staff")), "main",
                Map.of(AlertEvent.CRASH, on("nosuch")));
        DiscordRouter r = router(s);
        Alert crash = alert(AlertEvent.CRASH);
        Alert lag = alert(AlertEvent.LAG_TREND);
        r.deliver(crash);
        r.deliver(lag);
        assertTrue(r.flush(Duration.ofSeconds(5)));
        assertEquals(List.of("/main " + expected(s, crash), "/main " + expected(s, lag)), received);
        assertEquals(List.of("crash: webhook \"nosuch\" not found in config.json; using defaultWebhook"), warnings);
    }

    @Test
    void noWebhookSendsNothingAndNoWarning() {
        DiscordRouter r = router(settings(Map.of(), "", Map.of()));
        r.deliver(alert(AlertEvent.CRASH));
        r.deliver(alert(AlertEvent.TEST));
        assertTrue(r.flush(Duration.ofSeconds(5)));
        assertTrue(received.isEmpty());
        assertTrue(created.isEmpty());
        assertTrue(warnings.isEmpty(), warnings.toString());
    }

    @Test
    void disabledEventSendsNothing() {
        SmtSettings s = settings(hooks("main", link("main")), "main",
                Map.of(AlertEvent.CRASH, new DiscordMessage(false, "", "", "", "")));
        DiscordRouter r = router(s);
        r.deliver(alert(AlertEvent.CRASH));
        Alert lag = alert(AlertEvent.LAG_TREND);
        r.deliver(lag);
        assertTrue(r.flush(Duration.ofSeconds(5)));
        assertEquals(List.of("/main " + expected(s, lag)), received);
    }

    @Test
    void sameUrlTwoNamesShareOneSender() {
        SmtSettings s = settings(hooks("main", link("main"), "alias", " " + link("main") + " ", "staff",
                link("staff")), "main", Map.of(AlertEvent.CRASH, on("alias")));
        DiscordRouter r = router(s);
        assertEquals(2, created.size());
        assertEquals(2, r.senders().size());
        r.deliver(alert(AlertEvent.CRASH));
        assertTrue(r.flush(Duration.ofSeconds(5)));
        assertEquals(1, received.size());
        assertTrue(received.get(0).startsWith("/main "));
    }

    @Test
    void reloadReusesSenderForSameUrl() {
        DiscordRouter first = router(settings(hooks("main", link("main"), "old", link("old")), "main", Map.of()));
        assertEquals(2, created.size());
        DiscordWebhookSink mainSender = created.get(0);
        DiscordWebhookSink oldSender = created.get(1);
        assertTrue(mainSender.sendsTo(URI.create(link("main"))));

        SmtSettings s2 = settings(hooks("renamed", link("main"), "new", link("new")), "renamed", Map.of());
        DiscordRouter second = router(s2, first.senders());
        assertEquals(3, created.size()); // only "new" got a fresh sender
        assertTrue(second.senders().stream().anyMatch(x -> x == mainSender));
        assertFalse(second.senders().contains(oldSender));

        // the reload hands the reused sender over: closing the old router must not close it
        first.keepOpen(second.senders());
        first.close();
        Alert a = alert(AlertEvent.TEST);
        second.deliver(a);
        assertTrue(second.flush(Duration.ofSeconds(5)));
        assertEquals(List.of("/main " + expected(s2, a)), received);
    }

    @Test
    void reusedSenderSurvivesAlertServiceReplace() throws InterruptedException {
        Map<Channel, ChannelSettings> channels = new EnumMap<>(Channel.class);
        for (Channel c : Channel.values()) {
            channels.put(c, new ChannelSettings(true, Severity.WARNING, Map.of()));
        }
        AlertDeduper deduper = new AlertDeduper(Clock.systemUTC(), Duration.ZERO);
        DiscordRouter first = router(settings(hooks("main", link("main"), "old", link("old")), "main", Map.of()));
        DiscordWebhookSink mainSender = created.get(0);
        // closed right after the old router, on the same closer thread: tells when the old router is closed
        CountDownLatch oldClosed = new CountDownLatch(1);
        AlertSink marker = new AlertSink() {
            @Override
            public Channel channel() {
                return Channel.DISCORD;
            }

            @Override
            public void deliver(Alert alert) {
            }

            @Override
            public void close() {
                oldClosed.countDown();
            }
        };
        AlertService svc = new AlertService(channels, List.of(first, marker), deduper, warnings::add);

        // what a reload does (ServerMultiTool.buildSinks): the new router reuses the sender, the old one keeps it open
        SmtSettings s2 = settings(hooks("main", link("main")), "main", Map.of());
        DiscordRouter second = router(s2, first.senders());
        assertTrue(second.senders().stream().anyMatch(x -> x == mainSender));
        first.keepOpen(second.senders());
        svc.replace(channels, List.of(second), deduper);
        assertTrue(oldClosed.await(10, TimeUnit.SECONDS));

        Alert a = alert(AlertEvent.CRASH, Severity.CRITICAL);
        svc.sendForced(a);
        assertTrue(svc.flush(Duration.ofSeconds(5)));
        assertEquals(List.of("/main " + expected(s2, a)), received);
    }

    @Test
    void urlInWebhookFieldIsNotEchoed() {
        SmtSettings s = settings(hooks("main", link("main")), "main",
                Map.of(AlertEvent.CRASH, on("https://discord.com/api/webhooks/123/secrettoken")));
        DiscordRouter r = router(s);
        Alert a = alert(AlertEvent.CRASH);
        r.deliver(a);
        assertTrue(r.flush(Duration.ofSeconds(5)));
        assertEquals(List.of("/main " + expected(s, a)), received);
        assertEquals(List.of("crash: the webhook setting looks like a link; put links in config.json webhooks and "
                + "use their name here"), warnings);
        assertTrue(warnings.stream().noneMatch(w -> w.contains("https") || w.contains("secrettoken")));
    }

    @Test
    void schemelessLinkInWebhookFieldIsNotEchoed() {
        SmtSettings s = settings(hooks("main", link("main")), "main",
                Map.of(AlertEvent.CRASH, on("discord.com/api/webhooks/123/secrettoken"),
                        AlertEvent.WATCHDOG, on("Discord-Staff"),
                        AlertEvent.FROZEN, on("mywebhooks")));
        DiscordRouter r = router(s);
        Alert a = alert(AlertEvent.CRASH);
        r.deliver(a);
        assertTrue(r.flush(Duration.ofSeconds(5)));
        assertEquals(List.of("/main " + expected(s, a)), received);
        String linkWarning = ": the webhook setting looks like a link; put links in config.json webhooks and "
                + "use their name here";
        assertEquals(List.of("crash" + linkWarning, "watchdog" + linkWarning, "frozen" + linkWarning), warnings);
        assertTrue(warnings.stream().noneMatch(w -> w.contains("secrettoken") || w.contains("discord.com")));
    }

    @Test
    void configuredNameThatLooksLikeLinkStillRoutes() {
        SmtSettings s = settings(hooks("discord-staff", link("staff"), "main", link("main")), " discord-staff ",
                Map.of(AlertEvent.CRASH, on("discord-staff")));
        DiscordRouter r = router(s);
        Alert crash = alert(AlertEvent.CRASH);
        Alert eventless = new Alert("lag", Severity.WARNING, "Lag", "x", Optional.empty(), List.of(),
                Optional.empty(), "k");
        r.deliver(crash);
        r.deliver(eventless);
        assertTrue(r.flush(Duration.ofSeconds(5)));
        assertEquals(List.of("/staff " + expected(s, crash), "/staff " + expected(s, eventless)), received);
        assertTrue(warnings.isEmpty(), warnings.toString());
    }

    @Test
    void unknownDefaultWebhookWarnsOnce() {
        router(settings(hooks("main", link("main")), "nosuch", Map.of()));
        assertEquals(List.of("defaultWebhook \"nosuch\" not found in config.json webhooks; events without their "
                + "own webhook will not be sent to Discord"), warnings);
    }

    @Test
    void linkInDefaultWebhookIsNotEchoed() {
        router(settings(hooks("main", link("main")), "discord.com/api/webhooks/9/secrettoken", Map.of()));
        assertEquals(List.of("defaultWebhook looks like a link; put links in config.json webhooks and use its name "
                + "here"), warnings);
    }

    @Test
    void blankDefaultWebhookGivesNoWarning() {
        router(settings(hooks("main", link("main")), "  ", Map.of()));
        assertTrue(warnings.isEmpty(), warnings.toString());
    }

    @Test
    void invalidWebhookEntryWarnsByNameOnly() {
        SmtSettings s = settings(hooks("broken", "htps:/discord.com/api/webhooks/9/secrettoken", "main",
                link("main")), "main", Map.of());
        router(s);
        assertEquals(1, created.size());
        assertEquals(List.of("webhook \"broken\" in config.json is not a valid Discord link"), warnings);
    }

    @Test
    void swappedNameAndLinkIsNotEchoed() {
        SmtSettings s = settings(hooks("https://discord.com/api/webhooks/1/SECRET", "staff",
                "discord.com/api/webhooks/2/SECRET", "main"), "", Map.of());
        router(s);
        assertTrue(created.isEmpty());
        String text = "a webhook name looks like a link; put the name first and the link after the colon";
        assertEquals(List.of(text, text), warnings);
        assertFalse(s.toString().contains("SECRET"), s.toString());
        assertFalse(s.toString().contains("discord.com"), s.toString());
        assertTrue(s.toString().contains("webhooks=[<looks like a link>, <looks like a link>]"), s.toString());
    }

    @Test
    void unknownPlaceholdersWarnOncePerEvent() {
        SmtSettings s = settings(hooks("main", link("main")), "main",
                Map.of(AlertEvent.LAG_HEALTHY, new DiscordMessage(true, "", "{a}", "{where}", "{b} {a} {mod}")));
        router(s);
        assertEquals(List.of("lagHealthy: unknown placeholders {a}, {where}, {b}"), warnings);
    }

    @Test
    void flushCoversAllSenders() {
        SmtSettings s = settings(hooks("main", link("main"), "staff", link("staff")), "main",
                Map.of(AlertEvent.CRASH, on("staff")));
        DiscordRouter r = router(s);
        for (int i = 0; i < 5; i++) {
            r.deliver(alert(AlertEvent.CRASH));
            r.deliver(alert(AlertEvent.LAG_TREND));
        }
        assertTrue(r.flush(Duration.ofSeconds(10)));
        assertEquals(5, received.stream().filter(x -> x.startsWith("/staff ")).count());
        assertEquals(5, received.stream().filter(x -> x.startsWith("/main ")).count());
    }

    @Test
    void eventlessAlertUsesDefaultLook() {
        SmtSettings s = settings(hooks("main", link("main")), "main", Map.of());
        DiscordRouter r = router(s);
        Alert a = new Alert("lag", Severity.WARNING, "Lag", "Too many items", Optional.empty(), List.of(),
                Optional.empty(), "k");
        r.deliver(a);
        assertTrue(r.flush(Duration.ofSeconds(5)));
        assertEquals(List.of("/main " + DiscordPayload.build(a, texts)), received);
    }

    @Test
    void sendTestOutcomes() {
        SmtSettings s = settings(hooks("main", link("main")), "",
                Map.of(AlertEvent.CRASH, new DiscordMessage(false, "main", "", "", ""),
                        AlertEvent.LAG_TREND, on("main")));
        DiscordRouter r = router(s);
        Alert lagInfo = alert(AlertEvent.LAG_TREND, Severity.INFO);
        assertEquals(DiscordRouter.TestOutcome.DISCORD_OFF, r.sendTest(lagInfo, false));
        assertEquals(DiscordRouter.TestOutcome.EVENT_OFF, r.sendTest(alert(AlertEvent.CRASH), true));
        assertEquals(DiscordRouter.TestOutcome.NO_WEBHOOK, r.sendTest(alert(AlertEvent.TEST), true));
        assertTrue(r.flush(Duration.ofSeconds(5)));
        assertTrue(received.isEmpty());
        assertEquals(DiscordRouter.TestOutcome.SENT, r.sendTest(lagInfo, true));
        assertTrue(r.flush(Duration.ofSeconds(5)));
        assertEquals(1, received.size());
        assertTrue(received.get(0).startsWith("/main "), received.get(0));
        assertTrue(received.get(0).contains("Test: Title lagTrend"), received.get(0));
    }

    @Test
    void sendTestTitleAlwaysSaysTest() {
        SmtSettings s = settings(hooks("main", link("main")), "main",
                Map.of(AlertEvent.CRASH, new DiscordMessage(true, "", "", "{server} crashed: {mod}", "")));
        DiscordRouter r = router(s);
        assertEquals(DiscordRouter.TestOutcome.SENT, r.sendTest(AlertSamples.sampleAlert(AlertEvent.CRASH, texts),
                true));
        // the built-in sample title already starts with the wording: not doubled
        assertEquals(DiscordRouter.TestOutcome.SENT, r.sendTest(AlertSamples.sampleAlert(AlertEvent.WATCHDOG, texts),
                true));
        assertTrue(r.flush(Duration.ofSeconds(5)));
        assertEquals(2, received.size());
        assertTrue(received.get(0).contains("\"title\":\"Test: Survival crashed: Example Mod\""), received.get(0));
        assertTrue(received.get(1).contains("\"title\":\"Test: watchdog\""), received.get(1));
        // a real alert is not changed
        r.deliver(alert(AlertEvent.CRASH));
        assertTrue(r.flush(Duration.ofSeconds(5)));
        assertTrue(received.get(2).contains("\"title\":\"Survival crashed: \""), received.get(2));
    }

    @Test
    void crashAlertHonoursRoutingAndEnabled() {
        Map<Channel, ChannelSettings> channels = new EnumMap<>(Channel.class);
        for (Channel c : Channel.values()) {
            channels.put(c, new ChannelSettings(true, Severity.WARNING, Map.of()));
        }
        SmtSettings s = settings(hooks("main", link("main"), "crash", link("crash")), "main",
                Map.of(AlertEvent.CRASH, on("crash"),
                        AlertEvent.WATCHDOG, new DiscordMessage(false, "", "", "", "")));
        DiscordRouter r = router(s);
        AlertService svc = new AlertService(channels, List.of(r), new AlertDeduper(Clock.systemUTC(), Duration.ZERO),
                warnings::add);
        Alert crash = alert(AlertEvent.CRASH, Severity.CRITICAL);
        svc.sendForced(crash);
        svc.sendForced(alert(AlertEvent.WATCHDOG, Severity.CRITICAL));
        svc.sendForced(alert(AlertEvent.LAG_TREND, Severity.INFO)); // below the Discord minimum
        assertTrue(svc.flush(Duration.ofSeconds(5)));
        assertEquals(List.of("/crash " + expected(s, crash)), received);
    }
}
