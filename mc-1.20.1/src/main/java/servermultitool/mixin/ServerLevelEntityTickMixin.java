package servermultitool.mixin;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import servermultitool.mc.lag.TickProbe;

/**
 * Skips entities in frozen chunks and times each top-level entity tick while an investigation runs. Passengers are
 * ticked inside their vehicle's tickNonPassenger, so their time counts for the vehicle.
 */
@Mixin(ServerLevel.class)
public abstract class ServerLevelEntityTickMixin {
    @Inject(method = "tickNonPassenger(Lnet/minecraft/world/entity/Entity;)V", at = @At("HEAD"), cancellable = true)
    private void servermultitool$tickHead(Entity entity, CallbackInfo ci) {
        if (TickProbe.anyFrozen && TickProbe.isFrozen((ServerLevel) (Object) this, entity)) {
            ci.cancel();
            return;
        }
        if (TickProbe.active) {
            TickProbe.entityStart();
        }
    }

    @Inject(method = "tickNonPassenger(Lnet/minecraft/world/entity/Entity;)V", at = @At("RETURN"))
    private void servermultitool$tickReturn(Entity entity, CallbackInfo ci) {
        if (TickProbe.active) {
            TickProbe.entityEnd((ServerLevel) (Object) this, entity);
        }
    }
}
