package dev.immersiveportals.classic.mixins.late;

import net.minecraft.client.network.NetHandlerPlayClient;
import net.minecraft.network.PacketBuffer;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;

import com.cleanroommc.modularui.api.UIFactory;
import com.cleanroommc.modularui.network.IPacket;
import com.cleanroommc.modularui.network.packets.OpenGuiPacket;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;

import dev.immersiveportals.classic.compat.ModularMenus;
import dev.immersiveportals.classic.compat.PortalModularClient;

@Mixin(value = OpenGuiPacket.class, remap = false)
public abstract class MixinPortalModularClientOpen {

    @Shadow
    private UIFactory<?> factory;

    @Shadow
    private int windowId;

    @Shadow
    private int networkId;

    @Shadow
    private PacketBuffer data;

    @WrapMethod(method = "executeClient")
    private IPacket ipclassic$openWindow(NetHandlerPlayClient handler, Operation<IPacket> original) {
        if (!(factory instanceof ModularMenus.Factory)) return original.call(handler);
        try {
            PortalModularClient.openClient(handler, windowId, networkId, data, () -> original.call(handler));
        } finally {
            if (data != null) data.release();
        }
        return null;
    }
}
