package dev.immersiveportals.classic.mixins.early;

import net.minecraft.network.INetHandler;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

import cpw.mods.fml.common.network.simpleimpl.MessageContext;
import cpw.mods.fml.relauncher.Side;

@Mixin(value = MessageContext.class, remap = false)
public interface AccessorPortalMessageContext {

    @Invoker("<init>")
    static MessageContext ipclassic$create(INetHandler handler, Side side) {
        throw new AssertionError();
    }
}
