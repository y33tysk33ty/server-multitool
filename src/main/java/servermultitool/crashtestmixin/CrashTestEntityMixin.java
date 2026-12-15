package servermultitool.crashtestmixin;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import servermultitool.mc.crash.CrashTestCommand;

/**
 * Test only (applied only with {@code -Dservermultitool.crashtest=true}, see {@code CrashTestMixinPlugin}).
 * {@code ServerLevel#tickNonPassenger} runs inside vanilla's {@code Level#guardEntityTick}, so throwing at its HEAD
 * (once, when {@code /smt crashtest entity} armed it) makes vanilla write a "Ticking entity" crash report naming that
 * entity. Not cancellable.
 */
@Mixin(ServerLevel.class)
public abstract class CrashTestEntityMixin {
    @Inject(method = "tickNonPassenger(Lnet/minecraft/world/entity/Entity;)V", at = @At("HEAD"))
    private void servermultitool$crashTest(Entity entity, CallbackInfo ci) {
        if (CrashTestCommand.entityArmed) {
            CrashTestCommand.entityTick();
        }
    }
}
