package servermultitool.mc.lag;

import java.io.IOException;
import java.lang.management.GarbageCollectorMXBean;
import java.lang.management.ManagementFactory;
import java.lang.management.MemoryUsage;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.OptionalLong;
import servermultitool.ServerMultiTool;
import servermultitool.core.lag.MemoryReading;

/**
 * Reads Java memory and garbage-collection time from the JVM, and the process's resident memory from
 * {@code /proc/self/status} (Linux only; empty elsewhere). Never throws.
 */
public final class MemoryProbe {
    private static final Path PROC_STATUS = Path.of("/proc/self/status");
    private static volatile boolean warned;

    private MemoryProbe() {
    }

    public static MemoryReading read() {
        long used = 0;
        long committed = 0;
        long max = 0;
        long gcMillis = 0;
        try {
            MemoryUsage heap = ManagementFactory.getMemoryMXBean().getHeapMemoryUsage();
            used = heap.getUsed();
            committed = heap.getCommitted();
            max = heap.getMax();
            for (GarbageCollectorMXBean gc : ManagementFactory.getGarbageCollectorMXBeans()) {
                long t = gc.getCollectionTime();
                if (t > 0) {
                    gcMillis += t;
                }
            }
        } catch (RuntimeException | LinkageError e) {
            warnOnce(e);
        }
        return new MemoryReading(used, committed, max, gcMillis, residentBytes());
    }

    private static OptionalLong residentBytes() {
        if (!Files.isReadable(PROC_STATUS)) {
            return OptionalLong.empty();
        }
        try {
            List<String> lines = Files.readAllLines(PROC_STATUS, StandardCharsets.UTF_8);
            return parseVmRss(lines);
        } catch (IOException | RuntimeException e) {
            warnOnce(e);
            return OptionalLong.empty();
        }
    }

    /** {@code VmRSS:   123456 kB} → bytes. */
    static OptionalLong parseVmRss(List<String> lines) {
        for (String line : lines) {
            if (line.startsWith("VmRSS:")) {
                String[] parts = line.substring(6).trim().split("\\s+");
                if (parts.length >= 1 && !parts[0].isEmpty()) {
                    return OptionalLong.of(Long.parseLong(parts[0]) * 1024L);
                }
            }
        }
        return OptionalLong.empty();
    }

    private static void warnOnce(Throwable e) {
        if (!warned) {
            warned = true;
            ServerMultiTool.LOGGER.warn("Lag Detective could not read the memory numbers ({}); memory findings may "
                    + "be missing.", e.getClass().getSimpleName());
        }
    }
}
