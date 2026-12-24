package dev.immersiveportals.classic.mixins.early;

import net.minecraft.world.chunk.NibbleArray;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(NibbleArray.class)
public interface AccessorPortalNibbleArray {

    @Accessor("depthBits")
    int ipclassic$depthBits();

    @Accessor("depthBitsPlusFour")
    int ipclassic$depthBitsPlusFour();
}
