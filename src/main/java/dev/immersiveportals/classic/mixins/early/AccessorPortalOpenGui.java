package dev.immersiveportals.classic.mixins.early;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

import cpw.mods.fml.common.network.internal.FMLMessage;

@Mixin(value = FMLMessage.OpenGui.class, remap = false)
public interface AccessorPortalOpenGui {

    @Accessor("windowId")
    int ipclassic$window();

    @Accessor("modId")
    String ipclassic$mod();

    @Accessor("x")
    int ipclassic$x();

    @Accessor("y")
    int ipclassic$y();

    @Accessor("z")
    int ipclassic$z();
}
