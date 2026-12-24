package dev.immersiveportals.classic.mixins.late;

import net.minecraft.network.NetHandlerPlayServer;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import com.cleanroommc.modularui.api.UIFactory;
import com.cleanroommc.modularui.network.IPacket;
import com.cleanroommc.modularui.network.packets.OpenGuiPacket;

import dev.immersiveportals.classic.compat.ModularMenus;

@Mixin(value = OpenGuiPacket.class, remap = false)
public abstract class MixinPortalModularOpen {

    @Shadow
    private UIFactory<?> factory;

    @Inject(method = "executeServer", at = @At("HEAD"), cancellable = true)
    private void ipclassic$serverOnly(NetHandlerPlayServer handler, CallbackInfoReturnable<IPacket> callback) {
        if (factory instanceof ModularMenus.Factory || ModularMenus.bound(handler.playerEntity.openContainer))
            callback.setReturnValue(null);
    }
}
