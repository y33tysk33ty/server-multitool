package servermultitool.mixin;

import net.minecraft.world.level.block.entity.BlockEntity;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import servermultitool.mc.lag.TickProbe;

/** Skips frozen block entities and times each block entity tick while an investigation runs. */
@Mixin(targets = "net.minecraft.world.level.chunk.LevelChunk$BoundTickingBlockEntity")
public abstract class BoundTickingBlockEntityMixin {
    @Shadow
    @Final
    private BlockEntity blockEntity;

    @Inject(method = "tick()V", at = @At("HEAD"), cancellable = true)
    private void servermultitool$tickHead(CallbackInfo ci) {
        if (TickProbe.anyFrozen && TickProbe.isFrozen(blockEntity)) {
            ci.cancel();
            return;
        }
        if (TickProbe.active) {
            TickProbe.blockEntityStart();
        }
    }

    @Inject(method = "tick()V", at = @At("RETURN"))
    private void servermultitool$tickReturn(CallbackInfo ci) {
        if (TickProbe.active) {
            TickProbe.blockEntityEnd(blockEntity);
        }
    }
}
