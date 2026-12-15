package servermultitool.mixin;

import net.minecraft.CrashReport;
import net.minecraft.server.MinecraftServer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import servermultitool.mc.crash.QuickCrash;

/**
 * Crash Detective's crash-time hook. {@code MinecraftServer#onServerCrash} is called from {@code runServer}'s catch
 * block right after vanilla saved its crash report and before the server stops ({@code DedicatedServer} does not
 * override it). Not cancellable and never throws: vanilla carries on exactly as before.
 */
@Mixin(MinecraftServer.class)
public abstract class MinecraftServerCrashMixin {
    @Inject(method = "onServerCrash(Lnet/minecraft/CrashReport;)V", at = @At("HEAD"))
    private void servermultitool$onServerCrash(CrashReport report, CallbackInfo ci) {
        try {
            QuickCrash.onServerCrash(report);
        } catch (Throwable ignored) {
            // even a class that fails to load (e.g. heap full) must not change vanilla's crash handling
        }
    }
}
