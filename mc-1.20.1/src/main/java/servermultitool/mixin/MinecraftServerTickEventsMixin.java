package servermultitool.mixin;

import java.util.function.BooleanSupplier;
import net.minecraft.server.MinecraftServer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import servermultitool.mc.lag.TickProbe;

/**
 * Times the whole server tick, always (two clock reads per tick), and each Forge server/level tick-event post while
 * an investigation runs (all mods' tick handlers together).
 */
@Mixin(MinecraftServer.class)
public abstract class MinecraftServerTickEventsMixin {
    private static final String PRE_SERVER = "Lnet/minecraftforge/event/ForgeEventFactory;"
            + "onPreServerTick(Ljava/util/function/BooleanSupplier;Lnet/minecraft/server/MinecraftServer;)V";
    private static final String POST_SERVER = "Lnet/minecraftforge/event/ForgeEventFactory;"
            + "onPostServerTick(Ljava/util/function/BooleanSupplier;Lnet/minecraft/server/MinecraftServer;)V";
    private static final String PRE_LEVEL = "Lnet/minecraftforge/event/ForgeEventFactory;"
            + "onPreLevelTick(Lnet/minecraft/world/level/Level;Ljava/util/function/BooleanSupplier;)V";
    private static final String POST_LEVEL = "Lnet/minecraftforge/event/ForgeEventFactory;"
            + "onPostLevelTick(Lnet/minecraft/world/level/Level;Ljava/util/function/BooleanSupplier;)V";

    @Inject(method = "tickServer(Ljava/util/function/BooleanSupplier;)V", at = @At("HEAD"))
    private void servermultitool$fullTickStart(BooleanSupplier haveTime, CallbackInfo ci) {
        TickProbe.fullTickStart();
    }

    /** At RETURN, so the end-of-tick server event (where mods such as Curvy Pipes work) is inside the time. */
    @Inject(method = "tickServer(Ljava/util/function/BooleanSupplier;)V", at = @At("RETURN"))
    private void servermultitool$fullTickEnd(BooleanSupplier haveTime, CallbackInfo ci) {
        TickProbe.fullTickEnd();
    }

    @Inject(method = "tickServer(Ljava/util/function/BooleanSupplier;)V",
            at = {@At(value = "INVOKE", target = PRE_SERVER), @At(value = "INVOKE", target = POST_SERVER)})
    private void servermultitool$serverEventBefore(BooleanSupplier haveTime, CallbackInfo ci) {
        if (TickProbe.active) {
            TickProbe.tickEventStart();
        }
    }

    @Inject(method = "tickServer(Ljava/util/function/BooleanSupplier;)V",
            at = {@At(value = "INVOKE", target = PRE_SERVER, shift = At.Shift.AFTER),
                    @At(value = "INVOKE", target = POST_SERVER, shift = At.Shift.AFTER)})
    private void servermultitool$serverEventAfter(BooleanSupplier haveTime, CallbackInfo ci) {
        if (TickProbe.active) {
            TickProbe.tickEventEnd();
        }
    }

    @Inject(method = "tickChildren(Ljava/util/function/BooleanSupplier;)V",
            at = {@At(value = "INVOKE", target = PRE_LEVEL), @At(value = "INVOKE", target = POST_LEVEL)})
    private void servermultitool$levelEventBefore(BooleanSupplier haveTime, CallbackInfo ci) {
        if (TickProbe.active) {
            TickProbe.tickEventStart();
        }
    }

    @Inject(method = "tickChildren(Ljava/util/function/BooleanSupplier;)V",
            at = {@At(value = "INVOKE", target = PRE_LEVEL, shift = At.Shift.AFTER),
                    @At(value = "INVOKE", target = POST_LEVEL, shift = At.Shift.AFTER)})
    private void servermultitool$levelEventAfter(BooleanSupplier haveTime, CallbackInfo ci) {
        if (TickProbe.active) {
            TickProbe.tickEventEnd();
        }
    }
}
