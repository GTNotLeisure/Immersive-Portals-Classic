package dev.immersiveportals.classic.mixins.late;

import net.minecraft.client.gui.inventory.GuiContainer;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import com.brandon3055.draconicevolution.client.gui.GUIDraconiumChest;
import com.brandon3055.draconicevolution.client.gui.GUIPlayerDetector;
import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;

import cpw.mods.fml.common.network.simpleimpl.IMessage;
import cpw.mods.fml.common.network.simpleimpl.SimpleNetworkWrapper;
import dev.immersiveportals.classic.compat.DraconicMenu;

@Mixin(value = { GUIDraconiumChest.class, GUIPlayerDetector.class }, remap = false)
public abstract class MixinPortalDraconicScreen {

    @WrapWithCondition(
        method = "*",
        at = @At(
            value = "INVOKE",
            target = "Lcpw/mods/fml/common/network/simpleimpl/SimpleNetworkWrapper;sendToServer(Lcpw/mods/fml/common/network/simpleimpl/IMessage;)V"),
        require = 1)
    private boolean ipclassic$send(SimpleNetworkWrapper channel, IMessage packet) {
        return !DraconicMenu.send(((GuiContainer) (Object) this).inventorySlots, packet);
    }
}
