package dev.immersiveportals.classic.mixins.early;

import net.minecraft.entity.EntityCreature;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.ai.EntityAIFollowParent;
import net.minecraft.entity.passive.EntityAnimal;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;

import dev.immersiveportals.classic.travel.PortalFollowing;

@Mixin(EntityAIFollowParent.class)
public abstract class MixinPortalFollowParent implements PortalFollowing.Goal {

    @Shadow
    private EntityAnimal parentAnimal;

    @Shadow
    private double field_75347_c;

    @Override
    public EntityLivingBase ipclassic$leader() {
        return parentAnimal;
    }

    @Override
    public double ipclassic$speed() {
        return field_75347_c;
    }

    @Override
    public boolean ipclassic$follows(EntityCreature follower, EntityLivingBase leader) {
        return follower instanceof EntityAnimal child && child.getGrowingAge() < 0
            && leader instanceof EntityAnimal adult
            && adult.getGrowingAge() >= 0
            && (parentAnimal == null || parentAnimal.isDead || parentAnimal == adult);
    }
}
