package servermultitool.core.lag;

import java.util.OptionalLong;

/** Memory numbers at one moment; processResidentBytes is empty when the OS number is not available. */
public record MemoryReading(
        long heapUsed, long heapCommitted, long heapMax, long gcMillisTotal, OptionalLong processResidentBytes) {}
