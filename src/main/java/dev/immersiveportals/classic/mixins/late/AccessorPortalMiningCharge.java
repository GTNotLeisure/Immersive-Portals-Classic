package dev.immersiveportals.classic.mixins.late;

import net.minecraft.entity.EntityLivingBase;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

import gtPlusPlus.core.entity.EntityPrimedMiningExplosive;

@Mixin(value = EntityPrimedMiningExplosive.class, remap = false)
public interface AccessorPortalMiningCharge {

    @Accessor("tntPlacedBy")
    public void ipclassic$setMiningIgniter(EntityLivingBase igniter);
}
