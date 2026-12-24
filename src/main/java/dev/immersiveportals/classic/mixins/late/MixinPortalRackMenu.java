package dev.immersiveportals.classic.mixins.late;

import net.minecraft.tileentity.TileEntity;
import net.minecraftforge.common.util.ForgeDirection;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import dev.immersiveportals.classic.client.MenuWorld;
import dev.immersiveportals.classic.client.PortalTileView;
import dev.immersiveportals.classic.compat.RackMenu;
import li.cil.oc.client.PacketSender$;
import li.cil.oc.common.tileentity.Rack;
import scala.Option;

@Mixin(value = PacketSender$.class, remap = false)
public abstract class MixinPortalRackMenu {

    @Inject(method = "sendRackMountableMapping", at = @At("HEAD"), cancellable = true, require = 0)
    private void ipclassic$rackConnection(Rack rack, int slot, int node, Option<ForgeDirection> side,
        CallbackInfo callback) {
        var tile = (TileEntity) (Object) rack;
        if (!(tile.getWorldObj() instanceof MenuWorld)) return;
        callback.cancel();
        if (PortalTileView.adapter(tile) instanceof RackMenu menu)
            menu.connect(slot, node, side.isDefined() ? side.get() : ForgeDirection.UNKNOWN);
    }

    @Inject(method = "sendRackRelayState", at = @At("HEAD"), cancellable = true, require = 0)
    private void ipclassic$rackRelay(Rack rack, boolean enabled, CallbackInfo callback) {
        var tile = (TileEntity) (Object) rack;
        if (!(tile.getWorldObj() instanceof MenuWorld)) return;
        callback.cancel();
        if (PortalTileView.adapter(tile) instanceof RackMenu) PortalTileView.configure(0, enabled ? 1 : 0);
    }
}
