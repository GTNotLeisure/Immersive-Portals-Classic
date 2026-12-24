package dev.immersiveportals.classic.mixins.early;

import net.minecraft.entity.EntityCreature;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.ai.EntityAITempt;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.item.Item;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;

import dev.immersiveportals.classic.travel.PortalFollowing;

@Mixin(EntityAITempt.class)
public abstract class MixinPortalTempt implements PortalFollowing.Goal {

    @Shadow
    private EntityPlayer temptingPlayer;

    @Shadow
    private boolean isRunning;

    @Shadow
    private boolean scaredByPlayerMovement;

    @Shadow
    private Item field_151484_k;

    @Shadow
    private double field_75282_b;

    @Override
    public EntityLivingBase ipclassic$leader() {
        return isRunning && !scaredByPlayerMovement ? temptingPlayer : null;
    }

    @Override
    public double ipclassic$speed() {
        return field_75282_b;
    }

    @Override
    public boolean ipclassic$follows(EntityCreature follower, EntityLivingBase leader) {
        if (!(leader instanceof EntityPlayer player) || isRunning && temptingPlayer != player) return false;
        var held = player.getCurrentEquippedItem();
        return held != null && held.stackSize > 0 && held.getItem() == field_151484_k;
    }
}
