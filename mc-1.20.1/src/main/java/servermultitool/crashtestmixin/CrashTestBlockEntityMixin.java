package servermultitool.crashtestmixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import servermultitool.mc.crash.CrashTestCommand;

/**
 * Test only (applied only with {@code -Dservermultitool.crashtest=true}, see {@code CrashTestMixinPlugin}). Just
 * before the block entity's ticker runs, inside vanilla's {@code try} in {@code BoundTickingBlockEntity#tick}, throws
 * once when {@code /smt crashtest blockentity} armed it, so vanilla's own catch writes a "Ticking block entity" crash
 * report naming that block entity. Not cancellable.
 */
@Mixin(targets = "net.minecraft.world.level.chunk.LevelChunk$BoundTickingBlockEntity")
public abstract class CrashTestBlockEntityMixin {
    private static final String TICKER = "Lnet/minecraft/world/level/block/entity/BlockEntityTicker;"
            + "tick(Lnet/minecraft/world/level/Level;Lnet/minecraft/core/BlockPos;"
            + "Lnet/minecraft/world/level/block/state/BlockState;Lnet/minecraft/world/level/block/entity/BlockEntity;)V";

    @Inject(method = "tick()V", at = @At(value = "INVOKE", target = TICKER))
    private void servermultitool$crashTest(CallbackInfo ci) {
        if (CrashTestCommand.blockEntityArmed) {
            CrashTestCommand.blockEntityTick();
        }
    }
}
