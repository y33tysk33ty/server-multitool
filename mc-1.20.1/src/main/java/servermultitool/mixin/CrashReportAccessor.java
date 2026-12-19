package servermultitool.mixin;

import java.util.List;
import net.minecraft.CrashReport;
import net.minecraft.CrashReportCategory;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/**
 * Reads a crash report's categories (the game has no getter), so Crash Detective can say what was ticking and where.
 * If this mixin did not apply, the cast fails and the crash note simply has no place.
 */
@Mixin(CrashReport.class)
public interface CrashReportAccessor {
    @Accessor("details")
    List<CrashReportCategory> servermultitool$getDetails();
}
