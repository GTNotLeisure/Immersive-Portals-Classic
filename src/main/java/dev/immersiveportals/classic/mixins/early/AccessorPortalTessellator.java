package dev.immersiveportals.classic.mixins.early;

import java.nio.ByteBuffer;

import net.minecraft.client.renderer.Tessellator;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(Tessellator.class)
public interface AccessorPortalTessellator {

    @Accessor("byteBuffer")
    public static ByteBuffer ipclassic$sharedBuffer() {
        throw new AssertionError();
    }

    @Accessor("isDrawing")
    boolean ipclassic$drawing();

    @Accessor("xOffset")
    double ipclassic$offsetX();

    @Accessor("yOffset")
    double ipclassic$offsetY();

    @Accessor("zOffset")
    double ipclassic$offsetZ();
}
