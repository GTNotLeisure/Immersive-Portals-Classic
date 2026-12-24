package dev.immersiveportals.classic.travel;

import net.minecraft.entity.EntityLivingBase;

import dev.immersiveportals.classic.core.math.LookAngles;
import dev.immersiveportals.classic.core.portal.PortalSnapshot;
import dev.immersiveportals.classic.mixins.early.AccessorPortalEquipment;
import dev.immersiveportals.classic.mixins.early.AccessorPortalLiving;

public class PortalLiving {

    private PortalLiving() {}

    public static void transfer(EntityLivingBase source, EntityLivingBase target, PortalSnapshot portal,
        PortalMotion arrival) {
        /**
         * Read both axes first because a local move applies the new rotation to the source itself.
         */
        float head = warpedYaw(portal, source.rotationYawHead, source.rotationPitch, arrival.yaw());
        float body = warpedYaw(portal, source.renderYawOffset, 0, arrival.yaw());
        double walking = PortalFollowing.walkingSpeed(source, portal, arrival);
        /**
         * Gravity transitions use the destination entity clock when the arrival is applied.
         */
        if (source != target) target.ticksExisted = source.ticksExisted;
        arrival.apply(target);
        target.prevRotationYawHead = target.rotationYawHead = head;
        target.prevRenderYawOffset = target.renderYawOffset = body;
        if (walking > 0) PortalFollowing.resumeWalk(target, walking);
        if (source == target) return;

        target.limbSwing = source.limbSwing;
        target.limbSwingAmount = source.limbSwingAmount;
        target.prevLimbSwingAmount = source.prevLimbSwingAmount;
        target.isSwingInProgress = source.isSwingInProgress;
        target.swingProgressInt = source.swingProgressInt;
        target.swingProgress = source.swingProgress;
        target.prevSwingProgress = source.prevSwingProgress;
        target.arrowHitTimer = source.arrowHitTimer;
        target.setArrowCountInEntity(source.getArrowCountInEntity());
        if (source.isSneaking() != target.isSneaking()) target.setSneaking(source.isSneaking());
        if (source.isSprinting() != target.isSprinting()) target.setSprinting(source.isSprinting());
        if (source.isInvisible() != target.isInvisible()) target.setInvisible(source.isInvisible());
        restoreHealth(source, target);
        copyCombat(source, target);
    }

    private static float warpedYaw(PortalSnapshot portal, float yaw, float pitch, float fallback) {
        if (!Float.isFinite(yaw) || !Float.isFinite(pitch)) return fallback;
        return (float) LookAngles.yawOf(
            portal.warp()
                .applyDirection(LookAngles.direction(yaw, pitch)),
            fallback);
    }

    private static void restoreHealth(EntityLivingBase source, EntityLivingBase target) {
        /**
         * Vanilla strips equipment modifiers before saving and clamps health before re-equipping the copy.
         */
        float health = source.getHealth();
        if (health <= target.getMaxHealth() || target.getHealth() != target.getMaxHealth()
            || !(target instanceof AccessorPortalEquipment equipment)) return;
        for (var stack : equipment.ipclassic$equipment()) {
            if (stack != null) target.getAttributeMap()
                .applyAttributeModifiers(stack.getAttributeModifiers());
        }
        if (target.getMaxHealth() > target.getHealth()) target.setHealth(health);
    }

    private static void copyCombat(EntityLivingBase source, EntityLivingBase target) {
        target.prevHealth = source.prevHealth;
        target.hurtTime = source.hurtTime;
        target.maxHurtTime = source.maxHurtTime;
        target.attackTime = source.attackTime;
        target.attackedAtYaw = source.attackedAtYaw;
        target.hurtResistantTime = source.hurtResistantTime;
        target.maxHurtResistantTime = source.maxHurtResistantTime;
        if (!(source instanceof AccessorPortalLiving before) || !(target instanceof AccessorPortalLiving after)) return;
        after.ipclassic$setEntityAge(source.getAge());
        after.ipclassic$setJumpTicks(before.ipclassic$jumpTicks());
        after.ipclassic$setLastDamage(before.ipclassic$lastDamage());
        /**
         * Preserve temporary player loot credit without retaining the old world's AI targets or combat tracker.
         */
        int ticks = before.ipclassic$recentlyHit();
        var attacker = ticks > 0 ? before.ipclassic$attackingPlayer() : null;
        after.ipclassic$setRecentlyHit(ticks);
        after.ipclassic$setAttackingPlayer(attacker != null && !attacker.isDead ? attacker : null);
    }
}
