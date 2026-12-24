package dev.immersiveportals.classic.mixins.late;

import net.minecraft.entity.EntityLivingBase;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

import com.arc.bloodarsenal.common.entity.EntityBloodTNT;

@Mixin(value = EntityBloodTNT.class, remap = false)
public interface AccessorPortalBloodTnt {

    @Accessor("tntPlacedBy")
    public void ipclassic$setBloodIgniter(EntityLivingBase igniter);
}
