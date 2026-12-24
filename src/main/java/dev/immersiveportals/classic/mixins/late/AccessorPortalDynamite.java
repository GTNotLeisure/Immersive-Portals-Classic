package dev.immersiveportals.classic.mixins.late;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

import ic2.core.block.EntityDynamite;

@Mixin(value = EntityDynamite.class, remap = false)
public interface AccessorPortalDynamite {

    @Accessor("inGround")
    public boolean ipclassic$embedded();

    @Accessor("ticksInGround")
    public int ipclassic$groundTicks();

    @Accessor("ticksInGround")
    public void ipclassic$groundTicks(int ticks);
}
