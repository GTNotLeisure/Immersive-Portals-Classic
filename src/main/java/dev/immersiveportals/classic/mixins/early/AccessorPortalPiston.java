package dev.immersiveportals.classic.mixins.early;

import net.minecraft.tileentity.TileEntityPiston;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(TileEntityPiston.class)
public interface AccessorPortalPiston {

    @Accessor("shouldHeadBeRendered")
    boolean ipclassic$head();

    @Accessor("progress")
    void ipclassic$progress(float value);

    @Accessor("lastProgress")
    void ipclassic$previous(float value);
}
