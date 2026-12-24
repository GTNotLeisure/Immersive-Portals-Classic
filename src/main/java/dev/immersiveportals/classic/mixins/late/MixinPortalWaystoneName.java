package dev.immersiveportals.classic.mixins.late;

import net.blay09.mods.waystones.block.TileWaystone;
import net.blay09.mods.waystones.client.gui.GuiWaystoneName;
import net.blay09.mods.waystones.network.message.MessageRenameWaystone;
import net.blay09.mods.waystones.network.message.MessageWaystoneName;

import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;

import cpw.mods.fml.common.network.simpleimpl.IMessage;
import cpw.mods.fml.common.network.simpleimpl.SimpleNetworkWrapper;
import dev.immersiveportals.classic.compat.WaystoneMenu;

@Mixin(value = GuiWaystoneName.class, remap = false)
public abstract class MixinPortalWaystoneName {

    @Shadow
    @Final
    private TileWaystone tileWaystone;

    @WrapOperation(
        method = { "actionPerformed", "func_146284_a" },
        at = @At(
            value = "INVOKE",
            target = "Lcpw/mods/fml/common/network/simpleimpl/SimpleNetworkWrapper;sendToServer(Lcpw/mods/fml/common/network/simpleimpl/IMessage;)V"))
    private void ipclassic$name(SimpleNetworkWrapper network, IMessage message, Operation<Void> original) {
        if (message instanceof MessageWaystoneName edit
            && WaystoneMenu.submit(tileWaystone, edit.getName(), edit.isGlobal())) return;
        if (message instanceof MessageRenameWaystone rename
            && WaystoneMenu.submit(tileWaystone, rename.getNewName(), false)) return;
        original.call(network, message);
    }
}
