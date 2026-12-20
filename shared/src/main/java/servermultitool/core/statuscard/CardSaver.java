package servermultitool.core.statuscard;

import java.io.IOException;
import java.nio.file.Path;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.Supplier;
import servermultitool.core.text.Texts;

/** Writes the card's saved state on its own thread, and only when it changed. A failure is logged once. */
public final class CardSaver implements AutoCloseable {
    private final Path file;
    private final Supplier<String> snapshot;
    private final Texts texts;
    private final Consumer<String> warn;
    private final ExecutorService thread = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "SMT-StatusCard-Save");
        t.setDaemon(true);
        return t;
    });
    // save thread only
    private String written;
    private boolean failing;

    public CardSaver(Path file, Supplier<String> snapshot, Texts texts, Consumer<String> warn) {
        this.file = file;
        this.snapshot = snapshot;
        this.texts = texts;
        this.warn = warn;
    }

    /** Returns at once; from any thread. */
    public void saveSoon() {
        try {
            thread.execute(this::write);
        } catch (RejectedExecutionException e) {
            // closed: the last save is done
        }
    }

    private void write() {
        String now = snapshot.get();
        if (now.equals(written)) {
            return;
        }
        try {
            CardState.write(file, now);
            written = now;
            failing = false;
        } catch (IOException | RuntimeException e) {
            if (!failing) {
                failing = true;
                warn.accept(texts.get("statuscard.log.saveFailed", file.getFileName(), e.getClass().getSimpleName()));
            }
        }
    }

    /** The last save: waits up to 5 seconds for it. */
    @Override
    public void close() {
        saveSoon();
        thread.shutdown();
        try {
            thread.awaitTermination(5, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
