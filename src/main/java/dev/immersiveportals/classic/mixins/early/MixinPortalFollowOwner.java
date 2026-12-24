package dev.immersiveportals.classic.mixins.early;

import net.minecraft.entity.EntityCreature;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.ai.EntityAIFollowOwner;
import net.minecraft.entity.passive.EntityTameable;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;

import dev.immersiveportals.classic.travel.PortalFollowing;

@Mixin(EntityAIFollowOwner.class)
public abstract class MixinPortalFollowOwner implements PortalFollowing.Goal {

    @Shadow
    private EntityLivingBase theOwner;

    @Shadow
    private double field_75336_f;

    @Override
    public EntityLivingBase ipclassic$leader() {
        return theOwner;
    }

    @Override
    public double ipclassic$speed() {
        return field_75336_f;
    }

    @Override
    public boolean ipclassic$follows(EntityCreature follower, EntityLivingBase leader) {
        return follower instanceof EntityTameable pet && pet.isTamed()
            && !pet.isSitting()
            && leader.getUniqueID()
                .toString()
                .equalsIgnoreCase(pet.func_152113_b());
    }
}
