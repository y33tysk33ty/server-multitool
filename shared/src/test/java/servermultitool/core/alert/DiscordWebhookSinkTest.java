package servermultitool.core.alert;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.Authenticator;
import java.net.CookieHandler;
import java.net.InetSocketAddress;
import java.net.ProxySelector;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLParameters;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.ExecutorService;
import java.util.function.IntSupplier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class DiscordWebhookSinkTest {
    private HttpServer server;
    private ExecutorService serverExec;
    private final List<String> bodies = new CopyOnWriteArrayList<>();
    private final List<String> contentTypes = new CopyOnWriteArrayList<>();
    private final List<String> warnings = new CopyOnWriteArrayList<>();
    private final List<Duration> sleeps = new CopyOnWriteArrayList<>();
    private volatile IntSupplier status = () -> 204;
    private volatile String retryAfter;
    private volatile long handlerDelayMs;
    private final CountDownLatch release = new CountDownLatch(1);
    private DiscordWebhookSink sink;

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        serverExec = Executors.newCachedThreadPool(r -> {
            Thread t = new Thread(r);
            t.setDaemon(true);
            return t;
        });
        server.setExecutor(serverExec);
        server.createContext("/hook/secretpath", ex -> {
            bodies.add(new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            contentTypes.add(ex.getRequestHeaders().getFirst("Content-Type"));
            if (handlerDelayMs > 0) {
                try {
                    release.await(handlerDelayMs, TimeUnit.MILLISECONDS);
                } catch (InterruptedException ignored) {
                    Thread.currentThread().interrupt();
                }
            }
            int code = status.getAsInt();
            if (retryAfter != null && code == 429) {
                ex.getResponseHeaders().add("Retry-After", retryAfter);
            }
            ex.sendResponseHeaders(code, -1);
            ex.close();
        });
        server.start();
    }

    @AfterEach
    void stop() {
        release.countDown();
        if (sink != null) {
            sink.close();
        }
        server.stop(0);
        serverExec.shutdownNow();
    }

    private URI url() {
        return URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/hook/secretpath");
    }

    private DiscordWebhookSink newSink(int capacity, int attempts) {
        sink = new DiscordWebhookSink(url(),HttpClient.newHttpClient(),
                warnings::add, capacity, attempts, sleeps::add);
        return sink;
    }

    private static String payload(String title) {
        return "{\"content\":\"" + title + "\"}";
    }

    private void awaitRequests(int n) throws InterruptedException {
        long end = System.currentTimeMillis() + 5000;
        while (bodies.size() < n && System.currentTimeMillis() < end) {
            Thread.sleep(10);
        }
        assertEquals(n, bodies.size());
    }

    @Test
    void parseUrlRejectsJunk() {
        assertTrue(DiscordWebhookSink.parseUrl("").isEmpty());
        assertTrue(DiscordWebhookSink.parseUrl("   ").isEmpty());
        assertTrue(DiscordWebhookSink.parseUrl("discord").isEmpty());
        assertTrue(DiscordWebhookSink.parseUrl("ftp://x").isEmpty());
        assertTrue(DiscordWebhookSink.parseUrl(null).isEmpty());
        assertEquals(URI.create("https://discord.com/api/webhooks/1/abc"),
                DiscordWebhookSink.parseUrl("https://discord.com/api/webhooks/1/abc").orElseThrow());
    }

    @Test
    void looksLikeLinkCatchesPastedLinks() {
        assertTrue(DiscordWebhookSink.looksLikeLink("https://discord.com/api/webhooks/1/abc"));
        assertTrue(DiscordWebhookSink.looksLikeLink(" discord.com/api/webhooks/1/abc "));
        assertTrue(DiscordWebhookSink.looksLikeLink("a/b"));
        assertTrue(DiscordWebhookSink.looksLikeLink("DISCORD-staff"));
        assertTrue(DiscordWebhookSink.looksLikeLink("myWebhooks"));
        assertFalse(DiscordWebhookSink.looksLikeLink("staff"));
        assertFalse(DiscordWebhookSink.looksLikeLink(""));
        assertFalse(DiscordWebhookSink.looksLikeLink(null));
    }

    @Test
    void postsJsonToServer() throws Exception {
        newSink(50, 3).enqueue(payload("hello"));
        awaitRequests(1);
        assertEquals("application/json", contentTypes.get(0));
        assertEquals(payload("hello"), bodies.get(0));
    }

    @Test
    void retriesAfter429() throws Exception {
        int[] n = {0};
        status = () -> n[0]++ == 0 ? 429 : 204;
        retryAfter = "1";
        newSink(50, 3).enqueue(payload("a"));
        awaitRequests(2);
        long end = System.currentTimeMillis() + 2000;
        while (sleeps.isEmpty() && System.currentTimeMillis() < end) {
            Thread.sleep(10);
        }
        assertEquals(List.of(Duration.ofSeconds(1)), sleeps);
        assertTrue(warnings.isEmpty());
    }

    @Test
    void givesUpAfterMaxAttemptsAndWarnsOnceWithoutUrl() throws Exception {
        status = () -> 500;
        newSink(50, 3);
        sink.enqueue(payload("a"));
        sink.enqueue(payload("b"));
        awaitRequests(6);
        sink.close();
        assertEquals(6, bodies.size());
        assertEquals(1, warnings.size());
        String w = warnings.get(0);
        assertTrue(w.startsWith("Discord webhook: "));
        assertTrue(w.contains("500"));
        assertFalse(w.contains(String.valueOf(server.getAddress().getPort())));
        assertFalse(w.contains("secretpath"));
    }

    @Test
    void deliverNeverBlocks() {
        handlerDelayMs = 5000;
        newSink(50, 3);
        long t0 = System.nanoTime();
        for (int i = 0; i < 60; i++) {
            sink.enqueue(payload("n" + i));
        }
        long ms = (System.nanoTime() - t0) / 1_000_000;
        assertTrue(ms < 200, "deliver took " + ms + " ms");
        assertEquals(1, warnings.stream().filter(s -> s.contains("queue")).count());
    }

    @Test
    void replacingSinkStuckInSlowSendDoesNotWait() throws Exception {
        handlerDelayMs = 10_000;
        newSink(50, 3).enqueue(payload("slow"));
        awaitRequests(1);
        Map<Channel, ChannelSettings> on = new EnumMap<>(Channel.class);
        for (Channel c : Channel.values()) {
            on.put(c, new ChannelSettings(true, Severity.INFO, Map.of()));
        }
        DiscordWebhookSink slow = sink;
        AlertSink wrapper = new AlertSink() {
            @Override
            public Channel channel() {
                return Channel.DISCORD;
            }

            @Override
            public void deliver(Alert alert) {
                slow.enqueue(payload(alert.title()));
            }

            @Override
            public void close() {
                slow.close();
            }
        };
        AlertService svc = new AlertService(on, List.of(wrapper),
                new AlertDeduper(java.time.Clock.systemUTC(), Duration.ZERO), warnings::add);
        long t0 = System.nanoTime();
        svc.replace(on, List.of(), new AlertDeduper(java.time.Clock.systemUTC(), Duration.ZERO));
        long ms = (System.nanoTime() - t0) / 1_000_000;
        assertTrue(ms < 200, "replace took " + ms + " ms");
    }

    @Test
    void sendsToMatchesOnlyItsOwnUrl() {
        newSink(50, 3);
        assertTrue(sink.sendsTo(url()));
        assertFalse(sink.sendsTo(URI.create("http://127.0.0.1:1/hook/other")));
    }

    /** Throws a RuntimeException from send for the first {@code failures} calls, then delegates. */
    private static final class ThrowingClient extends HttpClient {
        private final HttpClient delegate = HttpClient.newHttpClient();
        private final AtomicInteger failures;

        ThrowingClient(int failures) {
            this.failures = new AtomicInteger(failures);
        }

        @Override
        public <T> HttpResponse<T> send(HttpRequest request, HttpResponse.BodyHandler<T> handler)
                throws IOException, InterruptedException {
            if (failures.getAndDecrement() > 0) {
                throw new IllegalStateException("unexpected");
            }
            return delegate.send(request, handler);
        }

        @Override
        public <T> CompletableFuture<HttpResponse<T>> sendAsync(HttpRequest request,
                                                                HttpResponse.BodyHandler<T> handler) {
            return delegate.sendAsync(request, handler);
        }

        @Override
        public <T> CompletableFuture<HttpResponse<T>> sendAsync(HttpRequest request,
                                                                HttpResponse.BodyHandler<T> handler,
                                                                HttpResponse.PushPromiseHandler<T> push) {
            return delegate.sendAsync(request, handler, push);
        }

        @Override
        public Optional<CookieHandler> cookieHandler() {
            return delegate.cookieHandler();
        }

        @Override
        public Optional<Duration> connectTimeout() {
            return delegate.connectTimeout();
        }

        @Override
        public Redirect followRedirects() {
            return delegate.followRedirects();
        }

        @Override
        public Optional<ProxySelector> proxy() {
            return delegate.proxy();
        }

        @Override
        public SSLContext sslContext() {
            return delegate.sslContext();
        }

        @Override
        public SSLParameters sslParameters() {
            return delegate.sslParameters();
        }

        @Override
        public Optional<Authenticator> authenticator() {
            return delegate.authenticator();
        }

        @Override
        public Version version() {
            return delegate.version();
        }

        @Override
        public Optional<Executor> executor() {
            return delegate.executor();
        }
    }

    @Test
    void unexpectedExceptionWarnsOnceAndWorkerContinues() throws Exception {
        sink = new DiscordWebhookSink(url(),new ThrowingClient(2),
                warnings::add, 50, 3, sleeps::add);
        sink.enqueue(payload("broken1"));
        sink.enqueue(payload("broken2"));
        sink.enqueue(payload("ok"));
        awaitRequests(1);
        assertEquals(1, warnings.size());
        String w = warnings.get(0);
        assertTrue(w.startsWith("Discord webhook: internal error ("));
        assertFalse(w.contains(String.valueOf(server.getAddress().getPort())));
        assertFalse(w.contains("secretpath"));
    }

    @Test
    void doesNotRetryAWebhookThatIsGone() throws Exception {
        for (int code : new int[]{404, 400, 401}) {
            bodies.clear();
            warnings.clear();
            status = () -> code;
            newSink(50, 3);
            sink.enqueue(payload("a"));
            sink.enqueue(payload("b"));
            awaitRequests(2);
            sink.close();
            assertEquals(2, bodies.size(), "HTTP " + code);
            assertEquals(1, warnings.size());
            assertTrue(warnings.get(0).contains(String.valueOf(code)));
            assertTrue(sleeps.isEmpty());
        }
    }
}
