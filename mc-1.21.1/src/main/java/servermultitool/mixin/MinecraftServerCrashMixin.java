package servermultitool.mixin;

import net.minecraft.CrashReport;
import net.minecraft.server.MinecraftServer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import servermultitool.mc.crash.QuickCrash;

/**
 * Crash Detective's crash-time hook. {@code MinecraftServer#onServerCrash} is called from {@code runServer}'s catch
 * block right after vanilla saved its crash report and before the server stops ({@code DedicatedServer} does not
 * override it). Some mods break that catch block (The Aether's menu library asks for a client class while the report is
 * filled in): then there is no report and no {@code onServerCrash}, so the crash is also noted when it begins and
 * handled when the server stops. Not cancellable and never throws: vanilla carries on exactly as before.
 */
@Mixin(MinecraftServer.class)
public abstract class MinecraftServerCrashMixin {
    /** Called first thing for a crash, before anything another mod can break: {@code runServer} is its only caller. */
    @Inject(method = "constructOrExtractCrashReport(Ljava/lang/Throwable;)Lnet/minecraft/CrashReport;", at = @At("RETURN"))
    private static void servermultitool$crashBegins(Throwable cause, CallbackInfoReturnable<CrashReport> cir) {
        try {
            QuickCrash.crashBegins(cir.getReturnValue());
        } catch (Throwable ignored) {
            // see below
        }
    }

    @Inject(method = "stopServer()V", at = @At("HEAD"))
    private void servermultitool$stopping(CallbackInfo ci) {
        try {
            QuickCrash.stopping();
        } catch (Throwable ignored) {
            // see below
        }
    }

    @Inject(method = "onServerCrash(Lnet/minecraft/CrashReport;)V", at = @At("HEAD"))
    private void servermultitool$onServerCrash(CrashReport report, CallbackInfo ci) {
        try {
            QuickCrash.onServerCrash(report);
        } catch (Throwable ignored) {
            // even a class that fails to load (e.g. heap full) must not change vanilla's crash handling
        }
    }
}
