package dev.immersiveportals.classic.mixins.late;

import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.world.World;
import net.minecraftforge.event.entity.player.PlayerInteractEvent;
import net.minecraftforge.event.entity.player.PlayerInteractEvent.Action;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import com.jaquadro.minecraft.storagedrawers.block.tile.TileEntityDrawers;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;

import dev.immersiveportals.classic.compat.StorageInteractions;
import dev.immersiveportals.classic.core.math.Vec3D;
import dev.immersiveportals.classic.server.PortalInteraction;

@Mixin(value = TileEntityDrawers.class, remap = false)
public abstract class MixinPortalDrawer {

    @WrapOperation(
        method = "onBlockClicked",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/entity/player/EntityPlayer;getDistanceSq(DDD)D",
            remap = true))
    private double ipclassic$drawerReach(EntityPlayer player, double x, double y, double z,
        Operation<Double> original) {
        var tile = (TileEntity) (Object) this;
        var ray = PortalInteraction.activeRay(player, tile);
        if (ray == null || StorageInteractions.click(player, tile) == null
            || x != tile.xCoord + 0.5
            || y != tile.yCoord - 1.0
            || z != tile.zCoord + 0.5) return original.call(player, x, y, z);
        return ray.projectedDistanceSquared(player, new Vec3D(x, y, z));
    }

    // The drawer packet normally posts its own event. The portal click already passed that event on this tile.
    @WrapOperation(
        method = "onBlockClicked",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraftforge/event/ForgeEventFactory;onPlayerInteract(Lnet/minecraft/entity/player/EntityPlayer;Lnet/minecraftforge/event/entity/player/PlayerInteractEvent$Action;IIIILnet/minecraft/world/World;)Lnet/minecraftforge/event/entity/player/PlayerInteractEvent;"))
    private PlayerInteractEvent ipclassic$drawerClick(EntityPlayer player, Action action, int x, int y, int z, int face,
        World world, Operation<PlayerInteractEvent> original) {
        var event = StorageInteractions.click(player, (TileEntity) (Object) this);
        if (event != null && event.action == action
            && event.world == world
            && event.face == face
            && event.x == x
            && event.y == y
            && event.z == z) return event;
        return original.call(player, action, x, y, z, face, world);
    }
}
