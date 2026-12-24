package dev.immersiveportals.classic.mixins.early;

import net.minecraft.entity.Entity;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;

import dev.immersiveportals.classic.portal.PortalMenuView;
import dev.immersiveportals.classic.server.PortalContainerSession;

@Mixin(Entity.class)
public abstract class MixinPortalDistance {

    @Unique
    private double ipclassic$projectedBlock(double x, double y, double z) {
        if ((Object) this instanceof EntityPlayerMP player) return PortalContainerSession.distance(player, x, y, z);
        if ((Object) this instanceof EntityPlayer player && player.openContainer != player.inventoryContainer)
            return PortalMenuView.distance(player, x, y, z);
        return -1;
    }

    @Unique
    private double ipclassic$projectedEntity(Entity other) {
        if ((Object) this instanceof EntityPlayerMP player) {
            double distance = PortalContainerSession.distance(player, other);
            if (distance >= 0) return distance;
        }
        if (other instanceof EntityPlayerMP player)
            return PortalContainerSession.distance(player, (Entity) (Object) this);
        if ((Object) this instanceof EntityPlayer player && player.openContainer != player.inventoryContainer)
            return PortalMenuView.distance(player, other);
        return other instanceof EntityPlayer player && player.openContainer != player.inventoryContainer
            ? PortalMenuView.distance(player, (Entity) (Object) this)
            : -1;
    }

    @ModifyReturnValue(method = "getDistanceSq", at = @At("RETURN"))
    private double ipclassic$blockDistance(double original, double x, double y, double z) {
        double squared = ipclassic$projectedBlock(x, y, z);
        return squared >= 0 ? squared : original;
    }

    @ModifyReturnValue(method = "getDistance", at = @At("RETURN"))
    private double ipclassic$linearBlockDistance(double original, double x, double y, double z) {
        double squared = ipclassic$projectedBlock(x, y, z);
        return squared >= 0 ? Math.sqrt(squared) : original;
    }

    @ModifyReturnValue(method = "getDistanceSqToEntity", at = @At("RETURN"))
    private double ipclassic$entityDistance(double original, Entity other) {
        double squared = ipclassic$projectedEntity(other);
        return squared >= 0 ? squared : original;
    }

    @ModifyReturnValue(method = "getDistanceToEntity", at = @At("RETURN"))
    private float ipclassic$linearEntityDistance(float original, Entity other) {
        double squared = ipclassic$projectedEntity(other);
        return squared >= 0 ? (float) Math.sqrt(squared) : original;
    }
}
