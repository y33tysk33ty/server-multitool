package servermultitool.core.crash;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/** Decides whether a hard kill left signs of a crash, and which ones. */
public final class CrashSigns {
    public enum Reason { MEMORY_FULL, FREEZE_RECORDED, HEAVY_LAG }

    private CrashSigns() {
    }

    public static boolean present(Optional<RollingSnapshot> snap, boolean freezeRecorded, CrashSettings s) {
        return !reasons(snap, freezeRecorded, s).isEmpty();
    }

    public static List<Reason> reasons(Optional<RollingSnapshot> snap, boolean freezeRecorded, CrashSettings s) {
        List<Reason> out = new ArrayList<>();
        if (snap != null && snap.isPresent()) {
            RollingSnapshot r = snap.get();
            if (r.memMax() > 0 && r.memUsed() * 100 >= (long) s.memoryFullPercent() * r.memMax()) {
                out.add(Reason.MEMORY_FULL);
            }
        }
        if (freezeRecorded) {
            out.add(Reason.FREEZE_RECORDED);
        }
        if (snap != null && snap.isPresent() && snap.get().mspt() >= s.crashSignMspt()) {
            out.add(Reason.HEAVY_LAG);
        }
        return out;
    }
}
