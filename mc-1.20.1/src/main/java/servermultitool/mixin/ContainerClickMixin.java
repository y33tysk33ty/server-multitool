package servermultitool.mixin;

import net.minecraft.network.protocol.game.ServerboundContainerClickPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import servermultitool.mc.playtime.PlaytimeModule;

/** Lets Playtime see clicks in chests, machines and the inventory, so that sorting things is not AFK. Changes nothing. */
@Mixin(ServerGamePacketListenerImpl.class)
public abstract class ContainerClickMixin {
    @Shadow
    public ServerPlayer player;

    @Inject(method = "handleContainerClick", at = @At("HEAD"))
    private void servermultitool$clicked(ServerboundContainerClickPacket packet, CallbackInfo ci) {
        if (player.serverLevel().getServer().isSameThread()) { // it first comes in on the network thread
            PlaytimeModule.current().ifPresent(m -> m.clickedSlot(player, packet.getSlotNum()));
        }
    }
}
