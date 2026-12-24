package dev.immersiveportals.classic.mixins.early;

import java.util.List;

import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.world.World;
import net.minecraftforge.common.ForgeHooks;
import net.minecraftforge.common.util.BlockSnapshot;
import net.minecraftforge.common.util.ForgeDirection;
import net.minecraftforge.event.world.BlockEvent.MultiPlaceEvent;
import net.minecraftforge.event.world.BlockEvent.PlaceEvent;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;

import dev.immersiveportals.classic.server.PortalInteraction;

@Mixin(value = ForgeHooks.class, remap = false)
public abstract class MixinPortalPlacement {

    @WrapOperation(
        method = "onPlaceItemIntoWorld",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/item/Item;onItemUse(Lnet/minecraft/item/ItemStack;Lnet/minecraft/entity/player/EntityPlayer;Lnet/minecraft/world/World;IIIIFFF)Z",
            remap = true))
    private static boolean ipclassic$place(Item item, ItemStack stack, EntityPlayer player, World world, int x, int y,
        int z, int side, float dx, float dy, float dz, Operation<Boolean> original) {
        boolean capture = world.captureBlockSnapshots && !world.restoringBlockSnapshots
            && world.capturedBlockSnapshots.isEmpty()
            && PortalInteraction.active(player, world);
        boolean used = false;
        try {
            used = original.call(item, stack, player, world, x, y, z, side, dx, dy, dz);
            return used;
        } finally {
            if (!used && capture) PortalInteraction.rollback(player, world, stack);
        }
    }

    @WrapOperation(
        method = "onPlaceItemIntoWorld",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraftforge/event/ForgeEventFactory;onPlayerBlockPlace(Lnet/minecraft/entity/player/EntityPlayer;Lnet/minecraftforge/common/util/BlockSnapshot;Lnet/minecraftforge/common/util/ForgeDirection;)Lnet/minecraftforge/event/world/BlockEvent$PlaceEvent;"),
        require = 1)
    private static PlaceEvent ipclassic$single(EntityPlayer player, BlockSnapshot snapshot, ForgeDirection direction,
        Operation<PlaceEvent> original, @Local(argsOnly = true) ItemStack stack) {
        try {
            return original.call(player, snapshot, direction);
        } catch (RuntimeException | LinkageError failure) {
            PortalInteraction.failedPlacement(player, stack, List.of(snapshot), failure);
            throw failure;
        }
    }

    @WrapOperation(
        method = "onPlaceItemIntoWorld",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraftforge/event/ForgeEventFactory;onPlayerMultiBlockPlace(Lnet/minecraft/entity/player/EntityPlayer;Ljava/util/List;Lnet/minecraftforge/common/util/ForgeDirection;)Lnet/minecraftforge/event/world/BlockEvent$MultiPlaceEvent;"),
        require = 1)
    private static MultiPlaceEvent ipclassic$multiple(EntityPlayer player, List<BlockSnapshot> snapshots,
        ForgeDirection direction, Operation<MultiPlaceEvent> original, @Local(argsOnly = true) ItemStack stack) {
        try {
            return original.call(player, snapshots, direction);
        } catch (RuntimeException | LinkageError failure) {
            PortalInteraction.failedPlacement(player, stack, snapshots, failure);
            throw failure;
        }
    }
}
