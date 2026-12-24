package dev.immersiveportals.classic.mixins.late;

import java.util.List;
import java.util.function.Predicate;

import net.minecraft.entity.Entity;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.inventory.IInventory;
import net.minecraft.item.ItemStack;
import net.minecraft.util.AxisAlignedBB;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;

import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;

import crazypants.enderio.config.Config;
import crazypants.enderio.item.ItemMagnet;
import crazypants.enderio.item.MagnetController;
import crazypants.util.BaublesUtil;
import dev.immersiveportals.classic.travel.PickupReach;
import dev.immersiveportals.classic.travel.PortalMagnet;
import dev.immersiveportals.classic.travel.PortalPickup;
import dev.immersiveportals.classic.travel.PortalTravel;

@Mixin(value = MagnetController.class, remap = false)
public abstract class MixinPortalEnderMagnet {

    @Shadow
    @Final
    private static double collisionDistanceSq;

    @Shadow
    @Final
    private static double speed;

    @Shadow
    @Final
    private static double speed4;

    @Unique
    private static ItemStack ipclassic$poweredMagnet(IInventory inventory, int limit) {
        if (inventory == null) return null;
        int end = Math.min(inventory.getSizeInventory(), limit);
        for (int slot = 0; slot < end; slot++) {
            var stack = inventory.getStackInSlot(slot);
            if (stack != null && stack.getItem() instanceof ItemMagnet
                && ItemMagnet.isActive(stack)
                && ItemMagnet.hasPower(stack)) return stack;
        }
        return null;
    }

    @Unique
    private static ItemStack ipclassic$activeTool(EntityPlayer player) {
        var tool = ipclassic$poweredMagnet(player.inventory, Config.magnetAllowInMainInventory ? 36 : 9);
        return tool == null ? ipclassic$poweredMagnet(
            BaublesUtil.instance()
                .getBaubles(player),
            Integer.MAX_VALUE) : tool;
    }

    @WrapOperation(
        method = "doHoover",
        at = @At(
            value = "INVOKE",
            target = "Lcrazypants/enderio/item/MagnetController;selectEntitiesWithinAABB(Lnet/minecraft/world/World;Lnet/minecraft/util/AxisAlignedBB;)Ljava/util/List;"))
    private List<Entity> ipclassic$pull(MagnetController controller, World world, AxisAlignedBB box,
        Operation<List<Entity>> original, @Local(argsOnly = true) EntityPlayer player) {
        var local = original.call(controller, world, box);
        if (!(player instanceof EntityPlayerMP) || !(world instanceof WorldServer server)
            || !PortalTravel.nearOpening(server, box)) return local;
        int limit = Config.magnetMaxItems <= 0 ? Integer.MAX_VALUE : Config.magnetMaxItems;
        if (local != null) limit -= local.size();
        if (limit <= 0) return local;
        var tool = ipclassic$activeTool(player);
        if (tool == null || player.worldObj != world) return local;
        // The native selector includes its blacklist and Botania suppression. It calls getChunk directly.
        var magnet = PortalMagnet.project(
            player,
            box,
            tool,
            local,
            (target, area) -> PickupReach
                .selectLoaded(target, area, (loaded, part) -> original.call(controller, loaded, part)),
            limit,
            false);
        if (magnet == null) return local;
        Predicate<PickupReach> powered = hit -> ipclassic$activeTool(player) == tool;
        for (var entry : magnet.entries()) {
            if (!(entry instanceof Entity entity)) continue;
            var hit = PortalMagnet.route(magnet, entity);
            if (hit == null) continue;
            double distance = hit.distance() * hit.distance();
            if (distance < collisionDistanceSq) {
                PortalPickup.collect(hit, powered);
                continue;
            }
            if (!PortalPickup.pull(hit, powered)) continue;
            // Work in the entity's axes. Native updates still own activation, equipment slots and energy drain.
            var delta = hit.face()
                .portal()
                .warp()
                .applyDirection(
                    hit.search()
                        .origin()
                        .sub(hit.projection()));
            entity.motionX += delta.x() * speed4 / distance;
            entity.motionY = delta.y() > 0 ? .12 : entity.motionY + delta.y() * speed;
            entity.motionZ += delta.z() * speed4 / distance;
            entity.velocityChanged = true;
        }
        return local;
    }
}
