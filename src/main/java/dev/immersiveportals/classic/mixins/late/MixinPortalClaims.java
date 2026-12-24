package dev.immersiveportals.classic.mixins.late;

import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.world.WorldServer;
import net.minecraftforge.event.entity.player.PlayerInteractEvent;
import net.minecraftforge.event.world.BlockEvent;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;

import dev.immersiveportals.classic.api.PortalUseEvent;
import dev.immersiveportals.classic.compat.Protection;
import dev.immersiveportals.classic.server.PortalInteraction;
import serverutils.data.ClaimedChunks;

@Mixin(value = ClaimedChunks.class, remap = false)
public abstract class MixinPortalClaims {

    // The vanilla event path uses player.dimension, which is still the source dimension during a portal click.
    @WrapOperation(
        method = "onPlayerInteraction",
        at = @At(
            value = "INVOKE",
            target = "Lserverutils/data/ClaimedChunks;blockBlockInteractions(Lnet/minecraft/entity/player/EntityPlayer;IIII)Z"),
        require = 0)
    private static boolean ipclassic$targetClaims(EntityPlayer player, int x, int y, int z, int metadata,
        Operation<Boolean> original, PlayerInteractEvent event) {
        if (event instanceof PortalUseEvent && event.world != player.worldObj
            && event.world instanceof WorldServer target
            && player instanceof EntityPlayerMP user) {
            return !Protection.allowUse(user, target, x, y, z);
        }
        return original.call(player, x, y, z, metadata);
    }

    @WrapOperation(
        method = "onPlayerInteraction",
        at = @At(
            value = "INVOKE",
            target = "Lserverutils/data/ClaimedChunks;blockBlockEditing(Lnet/minecraft/entity/player/EntityPlayer;IIII)Z"),
        require = 0)
    private static boolean ipclassic$click(EntityPlayer player, int x, int y, int z, int metadata,
        Operation<Boolean> original, PlayerInteractEvent event) {
        if (event instanceof PortalUseEvent && event.world != player.worldObj
            && event.world instanceof WorldServer target
            && player instanceof EntityPlayerMP user) return !Protection.allowEdit(user, target, x, y, z);
        return original.call(player, x, y, z, metadata);
    }

    @WrapOperation(
        method = "onBlockBreak",
        at = @At(
            value = "INVOKE",
            target = "Lserverutils/data/ClaimedChunks;blockBlockEditing(Lnet/minecraft/entity/player/EntityPlayer;IIII)Z"),
        require = 0)
    private static boolean ipclassic$break(EntityPlayer player, int x, int y, int z, int metadata,
        Operation<Boolean> original, BlockEvent.BreakEvent event) {
        if (event.world != player.worldObj && event.world instanceof WorldServer target
            && player instanceof EntityPlayerMP user
            && PortalInteraction.active(player, target)) return !Protection.allowEdit(user, target, x, y, z);
        return original.call(player, x, y, z, metadata);
    }

    @WrapOperation(
        method = "onBlockPlace",
        at = @At(
            value = "INVOKE",
            target = "Lserverutils/data/ClaimedChunks;blockBlockEditing(Lnet/minecraft/entity/player/EntityPlayer;IIII)Z"),
        require = 0)
    private static boolean ipclassic$place(EntityPlayer player, int x, int y, int z, int metadata,
        Operation<Boolean> original, BlockEvent.PlaceEvent event) {
        if (event.world != player.worldObj && event.world instanceof WorldServer target
            && player instanceof EntityPlayerMP user
            && PortalInteraction.active(player, target)) return !Protection.allowEdit(user, target, x, y, z);
        return original.call(player, x, y, z, metadata);
    }
}
