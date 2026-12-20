package servermultitool.mc.crash;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import net.minecraft.CrashReport;
import net.minecraft.CrashReportCategory;
import net.minecraft.Util;
import net.minecraft.server.MinecraftServer;
import net.neoforged.neoforge.server.ServerLifecycleHooks;
import servermultitool.core.crash.FreezeState;
import servermultitool.mc.statuscard.StatusCardModule;
import servermultitool.mixin.CrashReportAccessor;

/**
 * The crash-time entry points the mixins call. Everything is inside {@code catch (Throwable)}: these return quickly
 * and never throw into the game. Crash Detective's part does nothing while that tool is not running.
 */
public final class QuickCrash {
    /**
     * The freeze going on right now. The freeze watcher fills it; the watchdog hook uses its findings and does not
     * count a freeze that is already in the history a second time.
     */
    public static final FreezeState latestFreeze = new FreezeState();
    private static final int MAX_CATEGORIES = 8;

    private static volatile CrashDetectiveModule module;
    /** A crash the game began to handle and has not told us about yet. */
    private static volatile CrashReport unreported;

    private QuickCrash() {
    }

    static void install(CrashDetectiveModule m) {
        module = m;
    }

    static void uninstall(CrashDetectiveModule m) {
        if (module == m) {
            module = null;
        }
    }

    /** Handles a crash (or a watchdog stop, with {@code watchdog}) with no extra place information. */
    public static void onCrash(Throwable cause, boolean watchdog) {
        try {
            CrashDetectiveModule m = module;
            if (m != null) {
                m.quickCrash(cause, watchdog, Optional.empty(), 0);
            }
        } catch (Throwable ignored) {
            // never make a crash worse
        } finally {
            StatusCardModule.crashed(); // last, so the alert goes first; also when Crash Detective is off
        }
    }

    /** The game caught a crash; normally {@link #onServerCrash} follows once its report is saved. */
    public static void crashBegins(CrashReport report) {
        unreported = report;
    }

    /** The server stops: if its crash handling broke down on the way, the crash is handled here. */
    public static void stopping() {
        CrashReport report = unreported;
        if (report != null) {
            onServerCrash(report);
        }
    }

    /** From {@code MinecraftServer#onServerCrash} HEAD, on the server thread. */
    public static void onServerCrash(CrashReport report) {
        unreported = null;
        try {
            CrashDetectiveModule m = module;
            if (m == null || report == null) {
                return;
            }
            m.quickCrash(report.getException(), false, categories(report), 0);
        } catch (Throwable ignored) {
            // never make a crash worse
        } finally {
            StatusCardModule.crashed(); // last, so the alert goes first; also when Crash Detective is off
        }
    }

    /** From the watchdog thread, just before it ends the process. */
    public static void onWatchdog() {
        try {
            CrashDetectiveModule m = module;
            if (m == null) {
                return;
            }
            long stuckSeconds = 0;
            Error cause = new Error("watchdog");
            try {
                MinecraftServer server = ServerLifecycleHooks.getCurrentServer();
                if (server != null) {
                    stuckSeconds = Math.max(0, Util.getNanos() - server.getNextTickTime()) / 1_000_000_000L;
                    Thread t = server.getRunningThread();
                    if (t != null) {
                        cause.setStackTrace(t.getStackTrace());
                    }
                }
            } catch (Throwable ignored) {
                // attribute what we have
            }
            m.quickCrash(cause, true, Optional.empty(), stuckSeconds);
        } catch (Throwable ignored) {
            // never make a crash worse
        } finally {
            StatusCardModule.crashed(); // last, so the alert goes first; also when Crash Detective is off
        }
    }

    /** Each category as it prints itself; empty when the accessor did not apply. */
    private static Optional<List<String>> categories(CrashReport report) {
        try {
            List<CrashReportCategory> cats = ((CrashReportAccessor) report).servermultitool$getDetails();
            if (cats == null) {
                return Optional.empty();
            }
            List<String> out = new ArrayList<>();
            for (CrashReportCategory c : cats) {
                if (out.size() == MAX_CATEGORIES) {
                    break;
                }
                StringBuilder sb = new StringBuilder();
                c.getDetails(sb);
                out.add(sb.toString());
            }
            return Optional.of(out);
        } catch (Throwable t) {
            return Optional.empty();
        }
    }
}
