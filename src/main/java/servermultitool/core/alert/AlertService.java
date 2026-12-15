package servermultitool.core.alert;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

/** Dedupes, routes by channel settings and delivers; a failing sink never affects the others or the caller. */
public final class AlertService {
    private record State(Map<Channel, ChannelSettings> settings, List<AlertSink> sinks, AlertDeduper deduper) {
    }

    private final Consumer<String> warn;
    private final Set<AlertSink> inOutage = Collections.newSetFromMap(new IdentityHashMap<>());
    private volatile State state;

    public AlertService(Map<Channel, ChannelSettings> settings, List<AlertSink> sinks, AlertDeduper deduper,
                        Consumer<String> warn) {
        this.state = new State(Map.copyOf(settings), List.copyOf(sinks), deduper);
        this.warn = warn;
    }

    public void send(Alert alert) {
        State s = state;
        if (s.deduper().tryAcquire(alert.moduleId() + ":" + alert.dedupeKey())) {
            route(s, alert, null);
        }
    }

    /** The sinks in use now, so a reload can reuse ones whose settings did not change. */
    public List<AlertSink> sinks() {
        return state.sinks();
    }

    /** The deduper in use now, so a reload can keep it (and its cooldowns) when the cooldown did not change. */
    public AlertDeduper deduper() {
        return state.deduper();
    }

    public void sendForced(Alert alert) {
        route(state, alert, null);
    }

    /** Like {@link #sendForced(Alert)}, but only to sinks of the given channels (still subject to their settings). */
    public void sendForced(Alert alert, Set<Channel> only) {
        route(state, alert, only);
    }

    /**
     * Swaps in new settings, sinks and deduper. Old sinks not in the new list are closed on a short-lived daemon
     * thread, so the caller (the server thread on /smt reload) never waits for a slow sink to finish.
     */
    public void replace(Map<Channel, ChannelSettings> settings, List<AlertSink> sinks, AlertDeduper deduper) {
        State old = state;
        state = new State(Map.copyOf(settings), List.copyOf(sinks), deduper);
        Set<AlertSink> kept = Collections.newSetFromMap(new IdentityHashMap<>());
        kept.addAll(sinks);
        List<AlertSink> removed = new ArrayList<>();
        for (AlertSink sink : old.sinks()) {
            if (!kept.contains(sink)) {
                removed.add(sink);
            }
        }
        if (!removed.isEmpty()) {
            Thread closer = new Thread(() -> removed.forEach(this::closeQuietly), "SMT-SinkClose");
            closer.setDaemon(true);
            closer.start();
        }
    }

    /**
     * Waits for the sinks to deliver what they have queued, all within one shared {@code limit}. Returns true when
     * nothing is left queued. Never blocks longer than the limit (plus a sink's own overshoot) and never throws.
     */
    public boolean flush(java.time.Duration limit) {
        boolean allDone = true;
        try {
            long deadline = System.nanoTime() + Math.max(0, limit.toNanos());
            for (AlertSink sink : state.sinks()) {
                try {
                    long left = Math.max(0, deadline - System.nanoTime());
                    if (!sink.flush(java.time.Duration.ofNanos(left))) {
                        allDone = false;
                    }
                } catch (Throwable e) {
                    allDone = false;
                }
            }
        } catch (Throwable e) {
            return false;
        }
        return allDone;
    }

    /** Closes every current sink and waits for each (bounded by the sink); only for server shutdown. */
    public void close() {
        for (AlertSink sink : state.sinks()) {
            closeQuietly(sink);
        }
    }

    private void route(State s, Alert alert, Set<Channel> only) {
        for (AlertSink sink : s.sinks()) {
            if (only != null && !only.contains(sink.channel())) {
                continue;
            }
            ChannelSettings cs = s.settings().get(sink.channel());
            if (cs == null || !cs.accepts(alert)) {
                continue;
            }
            try {
                sink.deliver(alert);
                synchronized (inOutage) {
                    inOutage.remove(sink);
                }
            } catch (Throwable e) {
                // any Throwable (an OutOfMemoryError at crash time too): one failing sink never starves the next
                try {
                    boolean first;
                    synchronized (inOutage) {
                        first = inOutage.add(sink);
                    }
                    if (first) {
                        warn.accept("Alert delivery to " + sink.channel() + " failed: "
                                + e.getClass().getSimpleName());
                    }
                } catch (Throwable ignored) {
                    // the warning is lost; the next sink still gets the alert
                }
            }
        }
    }

    private void closeQuietly(AlertSink sink) {
        try {
            sink.close();
        } catch (Exception | LinkageError e) {
            warn.accept("Closing " + sink.channel() + " alert sink failed: " + e.getClass().getSimpleName());
        }
    }
}
