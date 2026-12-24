package dev.immersiveportals.classic.mixins.early;

import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.item.EntityTNTPrimed;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(EntityTNTPrimed.class)
public interface MixinPortalTnt {

    @Accessor("tntPlacedBy")
    public void ipclassic$setIgniter(EntityLivingBase igniter);
}
