package servermultitool.core.playtime;

import java.io.IOException;
import java.nio.file.Path;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * Writes the playtime file on its own thread. The server thread only copies the data; when writing falls behind,
 * only the newest snapshot is written. A failed write warns once and is tried again with the next save.
 */
public final class PlaytimeSaver implements AutoCloseable {
    private final Path file;
    private final PlaytimeStore store;
    private final Consumer<String> warn;
    private final AtomicReference<Supplier<String>> waiting = new AtomicReference<>();
    private final ExecutorService thread = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "SMT Playtime save");
        t.setDaemon(true);
        return t;
    });
    /** Save thread only. */
    private boolean failing;

    public PlaytimeSaver(Path file, PlaytimeStore store, Consumer<String> warn) {
        this.file = file;
        this.store = store;
        this.warn = warn;
    }

    /** Saves what changed, if anything did. Server thread only; returns at once. */
    public void saveSoon() {
        if (store.isDirty() && !thread.isShutdown()) {
            waiting.set(store.capture());
            thread.execute(this::write);
        }
    }

    private void write() {
        Supplier<String> text = waiting.getAndSet(null);
        if (text == null) {
            return; // an earlier run already wrote this newer snapshot
        }
        try {
            PlaytimeStore.write(file, text.get());
            failing = false;
        } catch (IOException | RuntimeException e) {
            store.markDirty();
            if (!failing) {
                failing = true;
                warn.accept("Couldn't save " + file.getFileName() + " (" + e.getClass().getSimpleName()
                        + "); trying again with every save");
            }
        }
    }

    /** The last save: waits up to 10 seconds for it. */
    @Override
    public void close() {
        saveSoon();
        thread.shutdown();
        try {
            if (!thread.awaitTermination(10, TimeUnit.SECONDS)) {
                warn.accept("Saving " + file.getFileName() + " takes longer than 10 seconds; not waiting for it");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
