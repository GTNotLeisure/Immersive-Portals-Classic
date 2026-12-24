package dev.immersiveportals.classic.mixins.early;

import java.util.List;

import net.minecraft.entity.Entity;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.util.AxisAlignedBB;
import net.minecraft.world.World;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;

import dev.immersiveportals.classic.core.portal.PlaneApproach;
import dev.immersiveportals.classic.portal.PortalRay;
import dev.immersiveportals.classic.travel.PortalPickup;

@Mixin(EntityPlayer.class)
public abstract class MixinPortalPickup implements PortalRay.Observer {

    @Unique
    private PortalPickup ipclassic$pickup;

    @Unique
    private final PlaneApproach ipclassic$origin = new PlaneApproach();

    @Override
    public PlaneApproach ipclassic$approach() {
        return ipclassic$origin;
    }

    @WrapMethod(method = "onLivingUpdate")
    private void ipclassic$pickupScope(Operation<Void> original) {
        var player = (EntityPlayer) (Object) this;
        if (player.worldObj != null) {
            double height = player.getEyeHeight() - (player.worldObj.isRemote ? player.getDefaultEyeHeight() : 0);
            ipclassic$origin.sample(player.dimension, player.posX, player.posY + height, player.posZ);
        }
        var previous = ipclassic$pickup;
        ipclassic$pickup = null;
        try {
            original.call();
        } finally {
            ipclassic$pickup = previous;
        }
    }

    @WrapOperation(
        method = "onLivingUpdate",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/world/World;getEntitiesWithinAABBExcludingEntity(Lnet/minecraft/entity/Entity;Lnet/minecraft/util/AxisAlignedBB;)Ljava/util/List;"))
    private List<Entity> ipclassic$nearby(World world, Entity mover, AxisAlignedBB area,
        Operation<List<Entity>> original) {
        var local = original.call(world, mover, area);
        if (mover != (Object) this || !(mover instanceof EntityPlayerMP player) || world.isRemote) return local;
        ipclassic$pickup = PortalPickup.scan(player, area, local);
        return ipclassic$pickup == null ? local : ipclassic$pickup.entries();
    }

    @WrapOperation(
        method = "collideWithPlayer",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/entity/Entity;onCollideWithPlayer(Lnet/minecraft/entity/player/EntityPlayer;)V"))
    private void ipclassic$collide(Entity entity, EntityPlayer player, Operation<Void> original) {
        if (ipclassic$pickup == null) original.call(entity, player);
        else ipclassic$pickup.collide(entity, () -> original.call(entity, player));
    }
}
