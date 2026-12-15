package servermultitool.core.alert;

import com.google.gson.JsonElement;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/**
 * Posts prebuilt Discord payloads to one webhook URL from one daemon worker thread. {@link #enqueue} never blocks.
 * The URL is a secret and never appears in warnings. {@link DiscordRouter} decides what goes to which sender.
 */
public final class DiscordWebhookSink {
    /** Pause between retries; injectable so tests do not wait. */
    public interface Sleeper {
        void sleep(Duration d) throws InterruptedException;
    }

    private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(10);
    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(10);
    private static final Duration DEFAULT_RETRY = Duration.ofSeconds(2);
    private static final Duration MAX_RETRY_WAIT = Duration.ofSeconds(30);
    private static final long CLOSE_WAIT_MS = 5000;

    private final URI url;
    private final HttpClient client;
    private final Consumer<String> warn;
    private final int queueCapacity;
    private final int maxAttempts;
    private final Sleeper sleeper;

    private final Object lock = new Object();
    private final ArrayDeque<String> queue = new ArrayDeque<>();
    private boolean closed;
    /** True while the worker holds a payload it took off the queue but has not finished sending. */
    private boolean sending;
    private boolean overflowWarned;
    private boolean outage; // only touched by the worker thread
    private final Thread worker;

    public DiscordWebhookSink(URI url, Consumer<String> warn) {
        this(url, HttpClient.newBuilder().connectTimeout(CONNECT_TIMEOUT).build(), warn, 50, 3,
                d -> Thread.sleep(d.toMillis()));
    }

    public DiscordWebhookSink(URI url, HttpClient client, Consumer<String> warn,
                              int queueCapacity, int maxAttempts, Sleeper sleeper) {
        this.url = url;
        this.client = client;
        this.warn = warn;
        this.queueCapacity = queueCapacity;
        this.maxAttempts = maxAttempts;
        this.sleeper = sleeper;
        this.worker = new Thread(this::run, "SMT-Discord");
        this.worker.setDaemon(true);
        this.worker.start();
    }

    public static Optional<URI> parseUrl(String raw) {
        if (raw == null || raw.isBlank()) {
            return Optional.empty();
        }
        try {
            URI uri = URI.create(raw.trim());
            String scheme = uri.getScheme();
            if (scheme == null || !(scheme.equalsIgnoreCase("http") || scheme.equalsIgnoreCase("https"))) {
                return Optional.empty();
            }
            if (uri.getHost() == null || uri.getHost().isBlank()) {
                return Optional.empty();
            }
            return Optional.of(uri);
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
    }

    /**
     * True when a value that should be a webhook name looks like a (secret) link, even without its scheme, so it is
     * never echoed: it contains {@code ://}, {@code /}, {@code discord} or {@code webhooks} (case ignored).
     */
    public static boolean looksLikeLink(String value) {
        if (value == null) {
            return false;
        }
        String v = value.trim().toLowerCase(java.util.Locale.ROOT);
        return v.contains("://") || v.contains("/") || v.contains("discord") || v.contains("webhooks");
    }

    /** True when this sink posts to the given URL; lets a reload keep the sink without exposing the URL. */
    public boolean sendsTo(URI other) {
        return url.equals(other);
    }

    /** Queues one finished webhook JSON body; drops the oldest when the queue is full. */
    public void enqueue(String payloadJson) {
        boolean warnNow = false;
        synchronized (lock) {
            if (closed) {
                return;
            }
            if (queue.size() >= queueCapacity) {
                queue.pollFirst();
                if (!overflowWarned) {
                    overflowWarned = true;
                    warnNow = true;
                }
            }
            queue.addLast(payloadJson);
            lock.notifyAll();
        }
        if (warnNow) {
            warn.accept("Discord webhook: queue is full, dropping the oldest alerts");
        }
    }

    /** Waits up to {@code limit} until nothing is queued or being sent; true when all was sent (or given up on). */
    public boolean flush(Duration limit) {
        long deadline = System.nanoTime() + Math.max(0, limit.toNanos());
        synchronized (lock) {
            while (!queue.isEmpty() || sending) {
                long left = deadline - System.nanoTime();
                if (left <= 0) {
                    return false;
                }
                try {
                    TimeUnit.NANOSECONDS.timedWait(lock, left);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return false;
                }
            }
            return true;
        }
    }

    public void close() {
        synchronized (lock) {
            closed = true;
            lock.notifyAll();
        }
        try {
            worker.join(CLOSE_WAIT_MS);
            if (worker.isAlive()) {
                worker.interrupt();
                worker.join(1000);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private void run() {
        while (true) {
            String next;
            synchronized (lock) {
                while (queue.isEmpty()) {
                    if (closed) {
                        return;
                    }
                    try {
                        lock.wait();
                    } catch (InterruptedException e) {
                        return;
                    }
                }
                next = queue.pollFirst();
                sending = true;
                if (queue.isEmpty()) {
                    overflowWarned = false; // overflow episode ends when the queue is empty
                }
            }
            try {
                send(next);
            } catch (InterruptedException e) {
                return;
            } catch (RuntimeException e) {
                // one bad payload must not kill the worker; report once per outage, class name only
                if (!outage) {
                    outage = true;
                    warn.accept("Discord webhook: internal error (" + e.getClass().getName() + ")");
                }
            } finally {
                synchronized (lock) {
                    sending = false;
                    lock.notifyAll();
                }
            }
        }
    }

    private void send(String payload) throws InterruptedException {
        HttpRequest request = HttpRequest.newBuilder(url)
                .timeout(REQUEST_TIMEOUT)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(payload, StandardCharsets.UTF_8))
                .build();
        String reason = "no attempt made";
        for (int attempt = 1; attempt <= maxAttempts; attempt++) {
            Duration wait = DEFAULT_RETRY;
            try {
                HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
                int code = response.statusCode();
                if (code >= 200 && code < 300) {
                    outage = false;
                    return;
                }
                reason = "HTTP " + code;
                if (code == 429) {
                    wait = retryAfter(response);
                } else if (code < 500) {
                    break; // the webhook is gone or refuses this message: trying again can't help
                }
            } catch (IOException e) {
                reason = e.getClass().getName();
            }
            if (attempt < maxAttempts) {
                sleeper.sleep(wait);
            }
        }
        if (!outage) {
            outage = true;
            warn.accept("Discord webhook: could not send alerts (" + reason + ")");
        }
    }

    private static Duration retryAfter(HttpResponse<String> response) {
        Double seconds = parseSeconds(response.headers().firstValue("Retry-After").orElse(null));
        if (seconds == null) {
            try {
                JsonElement e = JsonParser.parseString(response.body()).getAsJsonObject().get("retry_after");
                if (e != null) {
                    seconds = e.getAsDouble();
                }
            } catch (RuntimeException ignored) {
                // body is not the JSON we expected
            }
        }
        if (seconds == null || seconds < 0) {
            return DEFAULT_RETRY;
        }
        Duration d = Duration.ofMillis((long) Math.ceil(seconds * 1000));
        return d.compareTo(MAX_RETRY_WAIT) > 0 ? MAX_RETRY_WAIT : d;
    }

    private static Double parseSeconds(String s) {
        if (s == null) {
            return null;
        }
        try {
            return Double.parseDouble(s.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
