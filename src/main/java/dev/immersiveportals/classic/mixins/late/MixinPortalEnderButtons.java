package dev.immersiveportals.classic.mixins.late;

import net.minecraftforge.common.util.ForgeDirection;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;

import cpw.mods.fml.common.network.simpleimpl.IMessage;
import cpw.mods.fml.common.network.simpleimpl.SimpleNetworkWrapper;
import crazypants.enderio.gui.IoConfigRenderer;
import crazypants.enderio.gui.RedstoneModeButton;
import crazypants.enderio.machine.PacketIoMode;
import crazypants.enderio.machine.PacketRedstoneMode;
import crazypants.enderio.machine.alloy.GuiAlloySmelter;
import crazypants.enderio.machine.alloy.PacketClientState;
import crazypants.enderio.machine.gui.GuiButtonIoConfig;
import dev.immersiveportals.classic.client.PortalTileView;
import dev.immersiveportals.classic.compat.EnderMenus;
import io.netty.buffer.Unpooled;

@Mixin(
    value = { GuiAlloySmelter.class, RedstoneModeButton.class, GuiButtonIoConfig.class, IoConfigRenderer.class },
    remap = false)
public abstract class MixinPortalEnderButtons {

    @WrapWithCondition(
        method = "*",
        at = @At(
            value = "INVOKE",
            target = "Lcpw/mods/fml/common/network/simpleimpl/SimpleNetworkWrapper;sendToServer(Lcpw/mods/fml/common/network/simpleimpl/IMessage;)V"),
        require = 1)
    private boolean ipclassic$routeControl(SimpleNetworkWrapper channel, IMessage message) {
        // The redstone button calls setMode while the native screen is still being constructed.
        if (PortalTileView.constructing()) return false;
        var tile = PortalTileView.owner();
        if (tile == null) return true;
        if (!(message instanceof PacketIoMode || message instanceof PacketRedstoneMode
            || message instanceof PacketClientState)) return false;
        var data = Unpooled.buffer(16, 16);
        try {
            message.toBytes(data);
            if (data.readInt() != tile.xCoord || data.readInt() != tile.yCoord || data.readInt() != tile.zCoord)
                return false;
            int value = data.readUnsignedShort();
            if (message instanceof PacketIoMode) {
                int side = data.readUnsignedShort();
                PortalTileView.configure(
                    side == ForgeDirection.UNKNOWN.ordinal() ? EnderMenus.RESET_SIDES : EnderMenus.SIDE + side,
                    value);
            } else {
                PortalTileView.configure(
                    message instanceof PacketRedstoneMode ? EnderMenus.REDSTONE : EnderMenus.ALLOY_MODE,
                    value);
            }
            return false;
        } finally {
            data.release();
        }
    }
}
