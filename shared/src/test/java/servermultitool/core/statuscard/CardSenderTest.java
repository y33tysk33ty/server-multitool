package servermultitool.core.statuscard;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import servermultitool.core.text.Texts;
import servermultitool.testutil.TestClock;

class CardSenderTest {
    static final String TOKEN = "SecretToken";
    static final int HALF = 1;
    static final String POSTED = "{\"id\":\"999\"}";

    /** What the fake Discord answers to one request; status 0 cuts the connection. */
    record Answer(int status, String body, String retryAfter, CountDownLatch after) {
        static Answer of(int status, String body) {
            return new Answer(status, body, null, null);
        }
    }

    final List<String> requests = new CopyOnWriteArrayList<>();
    final ConcurrentLinkedQueue<Answer> answers = new ConcurrentLinkedQueue<>();
    final List<String> warnings = new CopyOnWriteArrayList<>();
    final List<String> remembered = new CopyOnWriteArrayList<>();
    final TestClock clock = new TestClock();
    HttpServer discord;
    ExecutorService threads;
    CardSender sender;

    @BeforeEach
    void start() throws IOException {
        discord = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        threads = Executors.newCachedThreadPool();
        discord.setExecutor(threads);
        discord.createContext("/", this::answer);
        discord.start();
    }

    @AfterEach
    void stop() {
        if (sender != null) {
            sender.close();
        }
        discord.stop(0);
        threads.shutdownNow();
        // whatever happened in a test: the secret part of the link is never in a warning
        for (String w : warnings) {
            assertFalse(w.contains(TOKEN) || w.contains("http://"), w);
        }
    }

    void answer(HttpExchange x) throws IOException {
        String body = new String(x.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        requests.add(x.getRequestMethod() + " " + x.getRequestURI().toString().replace("/api/webhooks/", "") + " " + body);
        Answer a = answers.isEmpty() ? Answer.of(200, POSTED) : answers.poll();
        if (a.after() != null) {
            try {
                a.after().await(10, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                // the test is over
            }
        }
        if (a.status() == 0) {
            x.close();
            return;
        }
        if (a.retryAfter() != null) {
            x.getResponseHeaders().add("Retry-After", a.retryAfter());
        }
        byte[] out = a.body().getBytes(StandardCharsets.UTF_8);
        if (a.status() == HALF) { // the answer begins and then nothing more comes
            x.sendResponseHeaders(200, 100);
            x.getResponseBody().write(out);
            x.getResponseBody().flush();
            return;
        }
        x.sendResponseHeaders(a.status(), out.length == 0 ? -1 : out.length);
        x.getResponseBody().write(out);
        x.close();
    }

    URI link(String id, String query) {
        return URI.create("http://127.0.0.1:" + discord.getAddress().getPort() + "/api/webhooks/" + id + "/" + TOKEN + query);
    }

    CardSender sender(String webhookId, String messageId) {
        HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
        sender = new CardSender(client, clock, Texts.loadDefault(), warnings::add, webhookId, messageId,
                (w, m) -> remembered.add(w + "/" + m));
        return sender;
    }

    /** One update, waited for. */
    void update(URI link, String json) {
        sender.update(link, json);
        assertTrue(sender.awaitIdle(Duration.ofSeconds(10)));
    }

    @Test
    void firstCardIsPostedAndRemembered() {
        sender(null, null);
        update(link("123", ""), "{1}");
        assertEquals(List.of("POST 123/SecretToken?wait=true {1}"), requests);
        assertEquals(List.of("123/999"), remembered);
        assertTrue(warnings.isEmpty(), warnings.toString());
    }

    @Test
    void nextCardEditsTheSameMessage() {
        sender(null, null);
        update(link("123", ""), "{1}");
        update(link("123", ""), "{2}");
        assertEquals("PATCH 123/SecretToken/messages/999 {2}", requests.get(1));
        assertEquals(1, remembered.size());
    }

    @Test
    void queryOfTheLinkIsKept() {
        sender(null, null);
        update(link("123", "?thread_id=5"), "{1}");
        update(link("123", "?thread_id=5"), "{2}");
        assertEquals(List.of("POST 123/SecretToken?thread_id=5&wait=true {1}",
                "PATCH 123/SecretToken/messages/999?thread_id=5 {2}"), requests);
    }

    @Test
    void deletedMessageIsPostedAgain() {
        answers.add(Answer.of(404, "{\"message\": \"Unknown Message\", \"code\": 10008}"));
        answers.add(Answer.of(200, "{\"id\":\"1000\"}"));
        sender("123", "999");
        update(link("123", ""), "{1}");
        assertEquals(2, requests.size(), requests.toString());
        assertTrue(requests.get(1).startsWith("POST"), requests.toString());
        assertEquals(List.of("123/1000"), remembered);
        assertTrue(warnings.isEmpty(), warnings.toString());
    }

    @Test
    void deletedWebhookDoesNotPost() {
        sender("123", "999");
        for (int i = 0; i < 3; i++) {
            answers.add(Answer.of(404, "{\"message\": \"Unknown Webhook\", \"code\": 10015}"));
            update(link("123", ""), "{1}");
        }
        assertEquals(3, requests.size(), requests.toString());
        assertTrue(requests.stream().allMatch(r -> r.startsWith("PATCH")), requests.toString());
        assertEquals(1, warnings.size(), warnings.toString());
        assertTrue(warnings.get(0).contains("status-card.json"), warnings.get(0));
    }

    @Test
    void serverErrorNeverPostsANewCard() {
        answers.add(Answer.of(500, ""));
        sender("123", "999");
        update(link("123", ""), "{1}");
        update(link("123", ""), "{2}");
        assertEquals(List.of("PATCH 123/SecretToken/messages/999 {1}", "PATCH 123/SecretToken/messages/999 {2}"), requests);
        assertEquals(1, warnings.size(), warnings.toString());
    }

    @Test
    void noAnswerToAFirstPostIsNotRepeatedSoon() {
        answers.add(new Answer(0, "", null, null));
        sender(null, null);
        update(link("123", ""), "{1}");
        clock.advance(Duration.ofSeconds(60));
        update(link("123", ""), "{2}");
        assertEquals(1, requests.size(), "the card may be there already: " + requests);
        clock.advance(CardSender.UNSURE_PAUSE);
        update(link("123", ""), "{3}");
        assertEquals(2, requests.size(), requests.toString());
        assertEquals(List.of("123/999"), remembered);
    }

    @Test
    void postWithAnUnreadableAnswerIsNotRepeatedSoon() {
        answers.add(Answer.of(200, "<html>"));
        sender(null, null);
        update(link("123", ""), "{1}");
        update(link("123", ""), "{2}");
        assertEquals(1, requests.size(), requests.toString());
        assertEquals(1, warnings.size(), warnings.toString());
    }

    @Test
    void unreachableDiscordIsTriedAtTheNextRefresh() {
        URI link = link("123", "");
        discord.stop(0);
        sender(null, null);
        update(link, "{1}");
        update(link, "{2}");
        assertEquals(1, warnings.size(), warnings.toString());
        assertTrue(remembered.isEmpty());
    }

    @Test
    void slowDownIsObeyed() {
        answers.add(new Answer(429, "{}", "40", null));
        sender("123", "999");
        update(link("123", ""), "{1}");
        clock.advance(Duration.ofSeconds(39));
        update(link("123", ""), "{2}");
        assertEquals(1, requests.size(), requests.toString());
        clock.advance(Duration.ofSeconds(1));
        update(link("123", ""), "{3}");
        assertEquals(2, requests.size(), requests.toString());
    }

    @Test
    void busySenderSkipsInsteadOfQueueing() {
        CountDownLatch go = new CountDownLatch(1);
        answers.add(new Answer(200, POSTED, null, go));
        sender("123", "999");
        sender.update(link("123", ""), "{1}");
        sender.update(link("123", ""), "{2}");
        sender.update(link("123", ""), "{3}");
        go.countDown();
        assertTrue(sender.awaitIdle(Duration.ofSeconds(10)));
        assertEquals(List.of("PATCH 123/SecretToken/messages/999 {1}"), requests);
    }

    @Test
    void anotherWebhookGetsANewCard() {
        sender("123", "999");
        update(link("456", ""), "{1}");
        assertTrue(requests.get(0).startsWith("POST 456/"), requests.toString());
        assertEquals(List.of("456/999"), remembered);
        assertEquals(1, warnings.size(), warnings.toString());
        assertTrue(warnings.get(0).contains("delete"), warnings.get(0));
    }

    @Test
    void finishWaitsForTheOneOnItsWay() throws Exception {
        CountDownLatch go = new CountDownLatch(1);
        answers.add(new Answer(200, POSTED, null, go));
        sender(null, null);
        sender.update(link("123", ""), "{1}");
        Thread release = new Thread(() -> {
            try {
                Thread.sleep(200);
            } catch (InterruptedException e) {
                // release at once
            }
            go.countDown();
        });
        release.start();
        sender.finish(link("123", ""), "{last}", Duration.ofSeconds(5));
        assertEquals(List.of("POST 123/SecretToken?wait=true {1}", "PATCH 123/SecretToken/messages/999 {last}"), requests);
    }

    @Test
    void nothingIsSentAfterFinish() {
        sender("123", "999");
        sender.finish(link("123", ""), "{last}", Duration.ofSeconds(5));
        update(link("123", ""), "{late}");
        sender.finish(link("123", ""), "{late}", Duration.ofSeconds(5));
        assertEquals(List.of("PATCH 123/SecretToken/messages/999 {last}"), requests);
    }

    @Test
    void finishKeepsItsLimit() {
        CountDownLatch never = new CountDownLatch(1);
        answers.add(new Answer(200, POSTED, null, never));
        answers.add(new Answer(200, POSTED, null, never));
        sender("123", "999");
        long start = System.nanoTime();
        sender.finish(link("123", ""), "{last}", Duration.ofMillis(300));
        assertTrue(System.nanoTime() - start < 1_000_000_000L, "took too long");
        sender.close();

        sender("123", "999");
        sender.update(link("123", ""), "{1}");
        start = System.nanoTime();
        sender.finish(link("123", ""), "{last}", Duration.ofMillis(300));
        assertTrue(System.nanoTime() - start < 1_000_000_000L, "took too long with one on its way");
        never.countDown();
    }

    @Test
    void anAnswerThatStopsHalfwayDoesNotBlockTheCard() {
        answers.add(Answer.of(HALF, "{"));
        sender("123", "999");
        long start = System.nanoTime();
        sender.timeout = Duration.ofMillis(500);
        sender.update(link("123", ""), "{1}");
        assertTrue(sender.awaitIdle(Duration.ofSeconds(4)), "still waiting for the rest of the answer");
        update(link("123", ""), "{2}");
        assertTrue(requests.get(1).endsWith("{2}"), requests.toString());
        assertEquals(1, warnings.size(), warnings.toString());
        assertTrue(System.nanoTime() - start < 5_000_000_000L);
    }

    @Test
    void serverErrorToAFirstPostIsNotRepeatedSoon() {
        answers.add(Answer.of(504, "<html>"));
        sender(null, null);
        update(link("123", ""), "{1}");
        clock.advance(Duration.ofSeconds(60));
        update(link("123", ""), "{2}");
        assertEquals(1, requests.size(), "the card may be there already: " + requests);
    }

    @Test
    void aSecondBadLinkIsReportedToo() {
        sender("123", "999");
        answers.add(Answer.of(404, "{\"code\": 10015}"));
        update(link("123", ""), "{1}");
        answers.add(Answer.of(401, "{\"code\": 50027}"));
        update(link("456", ""), "{2}");
        assertEquals(2, warnings.size(), warnings.toString());
        assertTrue(warnings.get(1).contains("401"), "no card was posted there: " + warnings);
    }

    @Test
    void goingBackToTheOldLinkKeepsTheOldCard() {
        sender("123", "999");
        answers.add(Answer.of(401, "{}"));
        update(link("456", ""), "{1}");
        update(link("123", ""), "{2}");
        assertEquals("PATCH 123/SecretToken/messages/999 {2}", requests.get(1));
    }

    @Test
    void aNewLinkIsTriedAtOnce() {
        answers.add(Answer.of(200, "<html>"));
        sender(null, null);
        update(link("123", ""), "{1}");
        update(link("456", ""), "{2}");
        assertEquals(List.of("456/999"), remembered);
    }

    @Test
    void aClockThatMovesWhileSendingSkipsNothing() {
        Clock moving = new Clock() {
            private Instant now = Instant.parse("2026-01-01T00:00:00Z");

            @Override
            public synchronized Instant instant() {
                now = now.plusNanos(100);
                return now;
            }

            @Override
            public ZoneId getZone() {
                return ZoneOffset.UTC;
            }

            @Override
            public Clock withZone(ZoneId zone) {
                return this;
            }
        };
        sender = new CardSender(HttpClient.newHttpClient(), moving, Texts.loadDefault(), warnings::add, "123", "999",
                (w, m) -> remembered.add(w + "/" + m));
        update(link("123", ""), "{1}");
        assertEquals(1, requests.size(), "nothing to wait for, yet the update was skipped");
    }

    @Test
    void theLastCardIsTriedTwice() {
        for (Answer bad : List.of(Answer.of(502, ""), new Answer(0, "", null, null), new Answer(429, "{}", "1", null))) {
            requests.clear();
            answers.add(bad);
            sender("123", "999");
            sender.finish(link("123", ""), "{last}", Duration.ofSeconds(3));
            assertEquals(2, requests.size(), bad + ": " + requests);
            sender.close();
        }
    }

    @Test
    void refusedLookSaysSo() {
        answers.add(Answer.of(400, "{\"embeds\": [\"nope " + TOKEN + "\"]}"));
        sender("123", "999");
        update(link("123", ""), "{1}");
        assertEquals(1, warnings.size(), warnings.toString());
        assertTrue(warnings.get(0).contains("status-card.json") && warnings.get(0).contains("look"), warnings.get(0));
    }

    @Test
    void warningsRepeatOnlyAfterItWorkedAgain() {
        sender("123", "999");
        List<Integer> seen = new ArrayList<>();
        for (int status : new int[] {500, 500, 200, 500}) {
            answers.add(Answer.of(status, "{}"));
            update(link("123", ""), "{1}");
            seen.add(warnings.size());
        }
        assertEquals(List.of(1, 1, 1, 2), seen);
    }
}
