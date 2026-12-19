package servermultitool.mixin;

import net.minecraft.server.dedicated.ServerWatchdog;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import servermultitool.mc.crash.QuickCrash;

/**
 * Crash Detective's watchdog hook. In {@code ServerWatchdog#run}, once a tick took longer than max-tick-time, vanilla
 * logs, saves its crash report and then calls the private {@code exit()}, which calls {@code System.exit(1)} (and
 * halts after 10 s). This injects just before that {@code exit()} call: vanilla's report is already on disk and the
 * process is still alive. Not cancellable and never throws: the watchdog still stops the server as before.
 */
@Mixin(ServerWatchdog.class)
public abstract class ServerWatchdogMixin {
    @Inject(method = "run()V",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/server/dedicated/ServerWatchdog;exit()V"))
    private void servermultitool$beforeWatchdogExit(CallbackInfo ci) {
        try {
            QuickCrash.onWatchdog();
        } catch (Throwable ignored) {
            // even a class that fails to load (e.g. heap full) must not stop the watchdog from ending the process
        }
    }
}
