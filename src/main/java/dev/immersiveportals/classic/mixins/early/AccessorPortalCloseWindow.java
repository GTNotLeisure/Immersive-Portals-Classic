package dev.immersiveportals.classic.mixins.early;

import net.minecraft.network.play.client.C0DPacketCloseWindow;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(C0DPacketCloseWindow.class)
public interface AccessorPortalCloseWindow {

    @Accessor("field_149556_a")
    int ipclassic$window();
}
