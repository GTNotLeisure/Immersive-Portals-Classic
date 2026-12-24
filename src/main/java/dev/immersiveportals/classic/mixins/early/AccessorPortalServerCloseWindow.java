package dev.immersiveportals.classic.mixins.early;

import net.minecraft.network.play.server.S2EPacketCloseWindow;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(S2EPacketCloseWindow.class)
public interface AccessorPortalServerCloseWindow {

    @Accessor("field_148896_a")
    int ipclassic$window();
}
