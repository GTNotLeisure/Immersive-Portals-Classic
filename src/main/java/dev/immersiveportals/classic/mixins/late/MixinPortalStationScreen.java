package dev.immersiveportals.classic.mixins.late;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;

import dev.immersiveportals.classic.client.MenuWorld;
import dev.immersiveportals.classic.client.PortalTileView;
import dev.immersiveportals.classic.compat.CraftingStationMenu;
import mantle.common.network.AbstractPacket;
import tconstruct.tools.gui.CraftingStationGui;
import tconstruct.tools.logic.CraftingStationLogic;
import tconstruct.util.network.CraftingStationDumpPacket;
import tconstruct.util.network.PacketPipeline;

@Mixin(value = CraftingStationGui.class, remap = false)
public abstract class MixinPortalStationScreen {

    @Shadow
    private CraftingStationLogic logic;

    @WrapWithCondition(
        method = "*",
        at = @At(
            value = "INVOKE",
            target = "Ltconstruct/util/network/PacketPipeline;sendToServer(Lmantle/common/network/AbstractPacket;)V"),
        require = 1)
    private boolean ipclassic$dump(PacketPipeline pipeline, AbstractPacket packet) {
        if (!(packet instanceof CraftingStationDumpPacket) || !(logic.getWorldObj() instanceof MenuWorld)) return true;
        if (PortalTileView.adapter(logic) instanceof CraftingStationMenu)
            PortalTileView.configure(CraftingStationMenu.DUMP, 0);
        return false;
    }
}
