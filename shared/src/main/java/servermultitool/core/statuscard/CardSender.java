package servermultitool.core.statuscard;

import com.google.gson.JsonElement;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.net.ConnectException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpConnectTimeoutException;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.channels.UnresolvedAddressException;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import servermultitool.core.alert.RetryAfter;
import servermultitool.core.text.Texts;

/**
 * Keeps one Discord message showing the newest card: posts it once, then edits it. Works on its own thread, one request
 * at a time; nothing queues up, because only the newest card matters. A failed update is not repeated here, the next
 * refresh is the next try; only the last card gets a second one. The webhook link is a secret and never part of a warning; neither is an exception's message.
 */
public final class CardSender implements CardOutput, AutoCloseable {
    /** After a first post without a clear answer: the card may be there, and posting again could make a second one. */
    static final Duration UNSURE_PAUSE = Duration.ofMinutes(5);
    /** For one request; a test makes it shorter. */
    Duration timeout = Duration.ofSeconds(10);
    private static final Duration LONGEST_SLOW_DOWN = Duration.ofHours(1);
    private static final int UNKNOWN_MESSAGE = 10008;

    private final HttpClient client;
    private final Clock clock;
    private final Texts texts;
    private final Consumer<String> warn;
    private final BiConsumer<String, String> remember;
    private final ExecutorService thread = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "SMT-StatusCard");
        t.setDaemon(true);
        return t;
    });

    // guarded by this
    private boolean busy;
    private boolean finished;
    private boolean delivered;

    // sender thread only
    private String webhookId;
    private String messageId;
    private Instant notBefore = Instant.MIN;
    private URI lastLink;
    private final Set<String> warned = new HashSet<>();

    /**
     * @param webhookId the webhook that posted the remembered message, or null
     * @param messageId the remembered message, or null
     * @param remember  gets webhook number and message id when a new card was posted; called on the sender's thread
     */
    public CardSender(HttpClient client, Clock clock, Texts texts, Consumer<String> warn, String webhookId,
                      String messageId, BiConsumer<String, String> remember) {
        this.client = client;
        this.clock = clock;
        this.texts = texts;
        this.warn = warn;
        this.webhookId = webhookId;
        this.messageId = messageId;
        this.remember = remember;
    }

    @Override
    public synchronized void update(URI webhook, String json) {
        if (!busy && !finished) {
            start(webhook, json, System.nanoTime() + timeout.toNanos(), false);
        }
    }

    @Override
    public synchronized void finish(URI webhook, String json, Duration limit) {
        if (finished) {
            return;
        }
        finished = true;
        long deadline = System.nanoTime() + limit.toNanos();
        boolean idle = idleBefore(deadline); // a first card on its way: its id is needed to edit it
        delivered = false;
        // a second try: without it a stopped server would look online until its next start
        for (int i = 0; i < 2 && idle && !delivered; i++) {
            start(webhook, json, deadline, true);
            idle = idleBefore(deadline);
        }
    }

    /** Waits until nothing is being sent; false when that took too long. */
    synchronized boolean awaitIdle(Duration limit) {
        return idleBefore(System.nanoTime() + limit.toNanos());
    }

    /** Stops without sending anything more. */
    @Override
    public void close() {
        synchronized (this) {
            finished = true;
        }
        thread.shutdownNow();
    }

    /** Holding the lock. */
    private boolean idleBefore(long deadline) {
        while (busy) {
            long left = deadline - System.nanoTime();
            if (left <= 0) {
                return false;
            }
            try {
                TimeUnit.NANOSECONDS.timedWait(this, left);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return false;
            }
        }
        return true;
    }

    /** Holding the lock. */
    private void start(URI webhook, String json, long deadline, boolean last) {
        busy = true;
        try {
            thread.execute(() -> {
                boolean ok = false;
                try {
                    ok = send(webhook, json, deadline, last);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt(); // closed
                } catch (RuntimeException | LinkageError e) {
                    problem("failed", "statuscard.log.failed", e.getClass().getSimpleName());
                } finally {
                    synchronized (this) {
                        busy = false;
                        delivered = ok;
                        notifyAll();
                    }
                }
            });
        } catch (RejectedExecutionException e) {
            busy = false; // closed
        }
    }

    /** True when Discord took the card. */
    private boolean send(URI webhook, String json, long deadline, boolean last) throws InterruptedException {
        if (lastLink != null && !lastLink.equals(webhook)) { // what went wrong with another link says nothing here
            warned.clear();
            notBefore = Instant.MIN;
        }
        lastLink = webhook;
        String id = WebhookLink.id(webhook);
        // a webhook can only edit its own messages; the other one's is kept until there is a new card
        boolean mine = messageId != null && id.equals(webhookId);
        Instant now = clock.instant();
        if (now.isBefore(notBefore)) {
            Duration wait = Duration.between(now, notBefore);
            if (!last || !mine || wait.toNanos() >= deadline - System.nanoTime()) {
                return false;
            }
            TimeUnit.NANOSECONDS.sleep(wait.toNanos());
        }
        if (mine) {
            Edit done = edit(webhook, json, deadline);
            if (done != Edit.GONE) {
                return done == Edit.DONE;
            }
            messageId = null;
        }
        return post(webhook, id, json, deadline);
    }

    private enum Edit { DONE, FAILED, GONE }

    /** GONE only when Discord says so and a new message is needed. Every other problem keeps it: never two cards. */
    private Edit edit(URI webhook, String json, long deadline) throws InterruptedException {
        try {
            HttpResponse<String> r = request(WebhookLink.message(webhook, messageId), "PATCH", json, deadline);
            if (r.statusCode() / 100 == 2) {
                warned.clear();
                return Edit.DONE;
            } else if (r.statusCode() == 404 && number(r.body(), "code") == UNKNOWN_MESSAGE) {
                return Edit.GONE;
            } else {
                refused(r);
            }
        } catch (IOException | UnresolvedAddressException e) {
            problem("failed", "statuscard.log.failed", e.getClass().getSimpleName());
        }
        return Edit.FAILED;
    }

    private boolean post(URI webhook, String id, String json, long deadline) throws InterruptedException {
        String unsure;
        try {
            HttpResponse<String> r = request(WebhookLink.post(webhook), "POST", json, deadline);
            if (r.statusCode() / 100 != 2 && r.statusCode() < 500) {
                refused(r);
                return false;
            }
            String posted = r.statusCode() / 100 == 2 ? messageId(r.body()) : null;
            if (posted != null) {
                if (messageId != null) {
                    warn.accept(texts.get("statuscard.log.otherWebhook"));
                }
                messageId = posted;
                webhookId = id;
                warned.clear();
                remember.accept(id, posted);
                return true;
            }
            unsure = "HTTP " + r.statusCode();
        } catch (ConnectException | HttpConnectTimeoutException | UnresolvedAddressException e) {
            problem("failed", "statuscard.log.failed", e.getClass().getSimpleName()); // Discord never got it
            return false;
        } catch (IOException e) {
            unsure = e.getClass().getSimpleName();
        }
        notBefore = clock.instant().plus(UNSURE_PAUSE);
        problem("unsure", "statuscard.log.unsure", unsure, UNSURE_PAUSE.toMinutes());
        return false;
    }

    /** The client's own timeout ends when the answer begins, so the whole exchange is timed here too. */
    private HttpResponse<String> request(URI to, String method, String json, long deadline)
            throws IOException, InterruptedException {
        Duration left = Duration.ofNanos(Math.max(1_000_000, deadline - System.nanoTime()));
        CompletableFuture<HttpResponse<String>> answer = client.sendAsync(HttpRequest.newBuilder(to)
                .timeout(left)
                .header("Content-Type", "application/json")
                .method(method, HttpRequest.BodyPublishers.ofString(json, StandardCharsets.UTF_8))
                .build(), HttpResponse.BodyHandlers.ofString());
        try {
            return answer.get(left.toNanos(), TimeUnit.NANOSECONDS);
        } catch (TimeoutException e) {
            throw new HttpTimeoutException("no complete answer");
        } catch (ExecutionException e) {
            if (e.getCause() instanceof IOException io) {
                throw io;
            }
            if (e.getCause() instanceof RuntimeException r) {
                throw r;
            }
            throw new IOException(e.getCause());
        } finally {
            answer.cancel(true); // nothing to do when it is complete
        }
    }

    private void refused(HttpResponse<String> r) {
        int status = r.statusCode();
        switch (status) {
            case 429 -> notBefore = clock.instant().plus(RetryAfter.of(r, LONGEST_SLOW_DOWN));
            case 400 -> problem("refused", "statuscard.log.refused");
            case 401, 403, 404 -> problem("webhook", "statuscard.log.webhookGone", status);
            default -> problem("failed", "statuscard.log.failed", "HTTP " + status);
        }
    }

    /** Each kind of problem once, until a card got through. */
    private void problem(String kind, String text, Object... args) {
        if (warned.add(kind)) {
            warn.accept(texts.get(text, args));
        }
    }

    private static String messageId(String body) {
        try {
            JsonElement e = JsonParser.parseString(body).getAsJsonObject().get("id");
            String id = e == null ? "" : e.getAsString();
            return id.matches("\\d+") ? id : null;
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static int number(String body, String key) {
        try {
            return JsonParser.parseString(body).getAsJsonObject().get(key).getAsInt();
        } catch (RuntimeException e) {
            return -1;
        }
    }
}
