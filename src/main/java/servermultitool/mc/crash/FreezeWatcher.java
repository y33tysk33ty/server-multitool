package servermultitool.mc.crash;

import servermultitool.core.crash.FreezeWatcherCore;

/**
 * The freeze watcher thread: a daemon named {@value #THREAD_NAME} that runs one {@link FreezeWatcherCore} check
 * about once a second. This thread is the only caller of the core (and of the {@code FreezeWatch} inside it). Each
 * loop body is inside {@code catch (Throwable)}; an interrupt ends the loop. It never touches the game: it only
 * reads volatile values and the server thread's stack.
 */
final class FreezeWatcher {
    static final String THREAD_NAME = "SMT-FreezeWatch";
    private static final long CHECK_MILLIS = 1000;
    private static final long JOIN_MILLIS = 2000;

    private final FreezeWatcherCore core;
    private volatile boolean running;
    private volatile Thread thread;

    FreezeWatcher(FreezeWatcherCore core) {
        this.core = core;
    }

    void start() {
        stop();
        running = true;
        Thread t = new Thread(this::loop, THREAD_NAME);
        t.setDaemon(true);
        thread = t;
        t.start();
    }

    /** Stops the thread and waits briefly for it; safe to call more than once, or when it never started. */
    void stop() {
        running = false;
        Thread t = thread;
        thread = null;
        if (t == null) {
            return;
        }
        try {
            t.interrupt();
            if (t != Thread.currentThread()) {
                t.join(JOIN_MILLIS);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Throwable ignored) {
            // the daemon thread ends with the JVM anyway
        }
    }

    private void loop() {
        while (running) {
            try {
                Thread.sleep(CHECK_MILLIS);
                if (!running) {
                    break;
                }
                core.checkOnce();
            } catch (InterruptedException e) {
                break;
            } catch (Throwable ignored) {
                // never let one bad check end the watcher
            }
        }
    }
}
