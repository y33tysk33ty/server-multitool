package servermultitool.core.alert;

public interface AlertSink {
    Channel channel();

    void deliver(Alert alert) throws Exception;

    default void close() {
    }

    /**
     * Waits up to {@code limit} for everything already handed to this sink to be delivered. Returns true when
     * nothing is left queued (the default, for sinks that deliver straight away). Must not wait longer than
     * {@code limit}.
     */
    default boolean flush(java.time.Duration limit) {
        return true;
    }
}
