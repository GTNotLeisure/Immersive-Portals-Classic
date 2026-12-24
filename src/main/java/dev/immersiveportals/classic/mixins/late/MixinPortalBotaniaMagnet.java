package dev.immersiveportals.classic.mixins.late;

import java.util.List;

import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.item.ItemStack;
import net.minecraft.util.AxisAlignedBB;
import net.minecraft.world.World;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.llamalad7.mixinextras.sugar.Share;
import com.llamalad7.mixinextras.sugar.ref.LocalRef;

import dev.immersiveportals.classic.core.math.Vec3D;
import dev.immersiveportals.classic.travel.PortalMagnet;
import dev.immersiveportals.classic.travel.PortalPickup;
import vazkii.botania.common.core.helper.Vector3;
import vazkii.botania.common.item.equipment.bauble.ItemMagnetRing;

@Mixin(value = ItemMagnetRing.class, remap = false)
public abstract class MixinPortalBotaniaMagnet {

    @WrapOperation(
        method = "onWornTick",
        at = @At(
            value = "INVOKE",
            remap = true,
            target = "Lnet/minecraft/world/World;getEntitiesWithinAABB(Ljava/lang/Class;Lnet/minecraft/util/AxisAlignedBB;)Ljava/util/List;"))
    private List<?> ipclassic$nearby(World world, Class<?> type, AxisAlignedBB box, Operation<List<?>> original,
        @Local(argsOnly = true) ItemStack ring, @Local(argsOnly = true) EntityLivingBase wearer,
        @Share("ipclassic$magnet") LocalRef<PortalMagnet> active) {
        var local = original.call(world, type, box);
        if (!(wearer instanceof EntityPlayerMP player) || world.isRemote) return local;
        var magnet = PortalMagnet.project(player, type, box, ring, local, false);
        active.set(magnet);
        // Keep canPullItem, Solegnolia, matching limits and the ring's cooldown in the native loop.
        return magnet == null ? local : magnet.entries();
    }

    @WrapOperation(
        method = "onWornTick",
        at = @At(
            value = "INVOKE",
            target = "Lvazkii/botania/common/core/helper/MathHelper;setEntityMotionFromVector(Lnet/minecraft/entity/Entity;Lvazkii/botania/common/core/helper/Vector3;F)V"))
    private void ipclassic$pull(Entity entity, Vector3 target, float speed, Operation<Void> original,
        @Share("ipclassic$magnet") LocalRef<PortalMagnet> active) {
        var path = PortalMagnet.route(active.get(), entity);
        if (path != null) {
            if (!PortalPickup.pull(path, PortalMagnet::equipped)) return;
            var point = PortalMagnet.target(path, new Vec3D(target.x, target.y, target.z));
            target = new Vector3(point.x(), point.y(), point.z());
        }
        original.call(entity, target, speed);
        if (path != null) entity.velocityChanged = true;
    }
}
