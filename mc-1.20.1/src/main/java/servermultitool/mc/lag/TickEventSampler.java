package servermultitool.mc.lag;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import net.minecraft.server.MinecraftServer;
import net.minecraftforge.fml.ModList;
import net.minecraftforge.forgespi.language.IModFileInfo;
import net.minecraftforge.forgespi.language.IModInfo;
import net.minecraftforge.forgespi.language.ModFileScanData;
import servermultitool.ServerMultiTool;
import servermultitool.core.lag.PackageModIndex;
import servermultitool.core.lag.TickEventSplit;
import servermultitool.core.lag.TickTimings;

/**
 * Finds out which mods the Forge tick-event time belongs to. While an investigation runs, a daemon thread looks at
 * the server thread's stack every 5 ms, only while {@link TickProbe#eventSeq} shows a tick event, and counts the samples per
 * mod. Native frames count like any other frame. If the package index cannot be built, nothing is attributed and
 * the tick-event time is reported as one "not split" subject. Never lets a failure reach the game.
 */
public final class TickEventSampler {
    private static final long INTERVAL_MILLIS = 5;
    private static final String THREAD_NAME = "SMT-LagSampler";

    private final PackageModIndex index;
    private final Map<String, AtomicInteger> samples = new ConcurrentHashMap<>();
    private final AtomicInteger unattributed = new AtomicInteger();
    private volatile boolean running;
    private volatile Thread sampler;

    private TickEventSampler(PackageModIndex index) {
        this.index = index;
    }

    /** Builds the package index from the loaded mods. Call off the server thread, once, at module start. */
    public static TickEventSampler create() {
        PackageModIndex index = null;
        try {
            index = PackageModIndex.fromModPackages(buildPackageMap());
        } catch (RuntimeException | LinkageError e) {
            ServerMultiTool.LOGGER.warn("Lag Detective could not read the mod class lists ({}); tick-event time "
                    + "will not be split by mod.", e.getClass().getSimpleName());
        }
        return new TickEventSampler(index);
    }

    /**
     * The package-to-mod index of the loaded mods, built the same way the sampler builds its own; empty when the mod
     * class lists cannot be read. Slow (walks every mod's scan data): call off the server thread.
     */
    public static Optional<PackageModIndex> buildModIndex() {
        try {
            return Optional.of(PackageModIndex.fromModPackages(buildPackageMap()));
        } catch (RuntimeException | LinkageError e) {
            return Optional.empty();
        }
    }

    private static Map<String, Set<String>> buildPackageMap() {
        Map<String, Set<String>> packages = new HashMap<>();
        for (IModFileInfo file : ModList.get().getModFiles()) {
            if (file.getMods().isEmpty()) {
                continue;
            }
            // a file with several mods gives all its classes to the first one
            IModInfo mod = file.getMods().get(0);
            Set<String> own = packages.computeIfAbsent(mod.getModId(), k -> new HashSet<>());
            ModFileScanData scan = file.getFile().getScanResult();
            if (scan == null) {
                continue;
            }
            scan.getClasses().forEach(c -> {
                String name = c.clazz().getClassName();
                int dot = name.lastIndexOf('.');
                if (dot > 0) {
                    own.add(name.substring(0, dot));
                }
            });
        }
        return packages;
    }

    /**
     * A new sampler that shares this one's (read-only) package index. Use one per investigation, so a late sample
     * from an earlier run can never leak into the next one.
     */
    public TickEventSampler fresh() {
        return new TickEventSampler(index);
    }

    public boolean canAttribute() {
        return index != null;
    }

    /** Starts sampling {@code server}'s thread. Call when an investigation begins. */
    public void start(MinecraftServer server) {
        stopThread();
        samples.clear();
        unattributed.set(0);
        if (index == null) {
            return;
        }
        try {
            Thread target = server.getRunningThread();
            running = true;
            Thread t = new Thread(() -> sampleLoop(target), THREAD_NAME);
            t.setDaemon(true);
            sampler = t;
            t.start();
        } catch (RuntimeException | Error e) {
            running = false;
            ServerMultiTool.LOGGER.warn("Lag Detective could not start the stack sampler ({}).",
                    e.getClass().getSimpleName());
        }
    }

    /**
     * Stops sampling and adds one MOD_HANDLER subject per mod to {@code timings}, splitting its tick-event time by
     * sample share. Without samples the time stays unsplit (the ranker reports it as one subject). Server thread.
     */
    public void stopInto(TickTimings timings) {
        stopThread();
        try {
            Map<String, Integer> counts = new HashMap<>();
            samples.forEach((mod, n) -> counts.put(mod, n.get()));
            int lost = unattributed.get();
            samples.clear();
            unattributed.set(0);
            // without an index nothing was sampled: the ranker then reports the time as one "not split" subject
            if (index != null) {
                TickEventSplit.split(timings.tickEventNanos(), counts, lost).forEach(timings::add);
            }
        } catch (RuntimeException e) {
            ServerMultiTool.LOGGER.warn("Lag Detective could not split tick-event time ({}).",
                    e.getClass().getSimpleName());
        }
    }

    /** Stops the thread without reporting anything, e.g. on server stop. */
    public void abort() {
        stopThread();
        samples.clear();
    }

    private void stopThread() {
        running = false;
        Thread t = sampler;
        sampler = null;
        if (t != null) {
            t.interrupt();
        }
    }

    private void sampleLoop(Thread target) {
        boolean failedOnce = false;
        while (running) {
            try {
                Thread.sleep(INTERVAL_MILLIS);
                long before = TickProbe.eventSeq;
                if ((before & 1) == 1) {
                    StackTraceElement[] frames = target.getStackTrace();
                    // keep the sample only if the same tick event was running before and after the capture
                    if (TickProbe.eventSeq == before) {
                        Optional<String> mod = index.attribute(frames, PackageModIndex.DEFAULT_IGNORED);
                        if (mod.isPresent()) {
                            samples.computeIfAbsent(mod.get(), k -> new AtomicInteger()).incrementAndGet();
                        } else {
                            unattributed.incrementAndGet();
                        }
                    }
                }
            } catch (InterruptedException e) {
                return;
            } catch (RuntimeException e) {
                if (!failedOnce) {
                    failedOnce = true;
                    ServerMultiTool.LOGGER.warn("Lag Detective stack sampler hit a problem ({}); it keeps going.",
                            e.getClass().getSimpleName());
                }
            }
        }
    }
}
