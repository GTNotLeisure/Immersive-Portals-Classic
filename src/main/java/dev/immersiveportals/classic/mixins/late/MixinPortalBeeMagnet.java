package dev.immersiveportals.classic.mixins.late;

import java.util.List;

import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.entity.projectile.EntityArrow;
import net.minecraft.item.ItemStack;
import net.minecraft.util.AxisAlignedBB;
import net.minecraft.world.World;

import org.objectweb.asm.Opcodes;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.llamalad7.mixinextras.sugar.Share;
import com.llamalad7.mixinextras.sugar.ref.LocalBooleanRef;
import com.llamalad7.mixinextras.sugar.ref.LocalRef;

import dev.immersiveportals.classic.core.math.Vec3D;
import dev.immersiveportals.classic.travel.PortalMagnet;
import dev.immersiveportals.classic.travel.PortalPickup;
import magicbees.item.ItemMysteriousMagnet;

@Mixin(value = ItemMysteriousMagnet.class, remap = false)
public abstract class MixinPortalBeeMagnet {

    @WrapOperation(
        method = "onWornTick",
        at = @At(
            value = "INVOKE",
            remap = true,
            target = "Lnet/minecraft/world/World;getEntitiesWithinAABB(Ljava/lang/Class;Lnet/minecraft/util/AxisAlignedBB;)Ljava/util/List;"),
        require = 2)
    private List<?> ipclassic$nearby(World world, Class<?> type, AxisAlignedBB box, Operation<List<?>> original,
        @Local(argsOnly = true) ItemStack tool, @Local(argsOnly = true) EntityLivingBase wearer,
        @Share("ipclassic$magnet") LocalRef<PortalMagnet> active) {
        var local = original.call(world, type, box);
        if (!(wearer instanceof EntityPlayerMP player) || world.isRemote) return local;
        var magnet = PortalMagnet.project(player, type, box, tool, local, false);
        if (magnet == null) return local;
        if (type == EntityArrow.class) {
            // The higher-level bauble can destroy local arrows. Never remove an arrow from the player's
            // world using a foreign ID, or create a second stack for a projectile in another world.
            magnet.collectAll(
                false,
                entity -> entity instanceof EntityArrow arrow && arrow.canBePickedUp == 1
                    && arrow.shootingEntity != player,
                hit -> PortalMagnet.carried(hit) && tool.getItem() instanceof ItemMysteriousMagnet magnetItem
                    && magnetItem.isMagnetActive(tool));
            return local;
        }
        if (type != EntityItem.class) return local;
        active.set(magnet);
        return magnet.entries();
    }

    @WrapOperation(
        method = "onWornTick",
        at = @At(
            value = "FIELD",
            remap = true,
            target = "Lnet/minecraft/entity/item/EntityItem;age:I",
            opcode = Opcodes.GETFIELD),
        require = 1)
    private int ipclassic$canPull(EntityItem item, Operation<Integer> original,
        @Share("ipclassic$magnet") LocalRef<PortalMagnet> active, @Share("ipclassic$remote") LocalBooleanRef remote) {
        int age = original.call(item);
        var path = PortalMagnet.route(active.get(), item);
        remote.set(path != null);
        if (path == null || age < 10) return age;
        var tool = path.search()
            .tool();
        return PortalPickup.pull(
            path,
            hit -> PortalMagnet.carried(hit) && tool.getItem() instanceof ItemMysteriousMagnet magnet
                && magnet.isMagnetActive(tool)) ? age : Integer.MIN_VALUE;
    }

    @WrapOperation(
        method = "onWornTick",
        at = @At(
            value = "FIELD",
            remap = true,
            target = "Lnet/minecraft/entity/item/EntityItem;posX:D",
            opcode = Opcodes.GETFIELD,
            ordinal = 0),
        require = 1)
    private double ipclassic$projectX(EntityItem item, Operation<Double> original,
        @Share("ipclassic$magnet") LocalRef<PortalMagnet> active) {
        var path = PortalMagnet.route(active.get(), item);
        return path == null ? original.call(item)
            : path.projection()
                .x();
    }

    @WrapOperation(
        method = "onWornTick",
        at = @At(
            value = "FIELD",
            remap = true,
            target = "Lnet/minecraft/entity/item/EntityItem;posY:D",
            opcode = Opcodes.GETFIELD,
            ordinal = 0),
        require = 1)
    private double ipclassic$projectY(EntityItem item, Operation<Double> original,
        @Share("ipclassic$magnet") LocalRef<PortalMagnet> active) {
        var path = PortalMagnet.route(active.get(), item);
        return path == null ? original.call(item)
            : path.projection()
                .y();
    }

    @WrapOperation(
        method = "onWornTick",
        at = @At(
            value = "FIELD",
            remap = true,
            target = "Lnet/minecraft/entity/item/EntityItem;posZ:D",
            opcode = Opcodes.GETFIELD,
            ordinal = 0),
        require = 1)
    private double ipclassic$projectZ(EntityItem item, Operation<Double> original,
        @Share("ipclassic$magnet") LocalRef<PortalMagnet> active) {
        var path = PortalMagnet.route(active.get(), item);
        return path == null ? original.call(item)
            : path.projection()
                .z();
    }

    @WrapOperation(
        method = "onWornTick",
        at = @At(
            value = "FIELD",
            remap = true,
            target = "Lnet/minecraft/entity/item/EntityItem;motionZ:D",
            opcode = Opcodes.PUTFIELD),
        require = 1)
    private void ipclassic$rotatePull(EntityItem item, double z, Operation<Void> original,
        @Share("ipclassic$magnet") LocalRef<PortalMagnet> active) {
        var path = PortalMagnet.route(active.get(), item);
        if (path != null) {
            // The native calculation has already incorporated the wearer's movement on all three axes.
            var pull = path.face()
                .portal()
                .warp()
                .applyDirection(new Vec3D(item.motionX, item.motionY, z));
            item.motionX = pull.x();
            item.motionY = pull.y();
            z = pull.z();
        }
        original.call(item, z);
    }

    @WrapOperation(
        method = "onWornTick",
        at = @At(
            value = "INVOKE",
            remap = true,
            target = "Lnet/minecraft/world/World;playSoundEffect(DDDLjava/lang/String;FF)V"),
        require = 1)
    private void ipclassic$localSound(World world, double x, double y, double z, String sound, float volume,
        float pitch, Operation<Void> original, @Share("ipclassic$remote") LocalBooleanRef remote) {
        if (!remote.get()) original.call(world, x, y, z, sound, volume, pitch);
    }
}
