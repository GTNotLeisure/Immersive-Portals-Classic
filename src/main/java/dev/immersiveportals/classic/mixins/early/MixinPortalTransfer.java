package dev.immersiveportals.classic.mixins.early;

import net.minecraft.entity.Entity;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.server.management.PlayerManager;
import net.minecraft.server.management.ServerConfigurationManager;
import net.minecraft.world.Teleporter;
import net.minecraft.world.WorldServer;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;

import dev.immersiveportals.classic.travel.PortalRelations;
import dev.immersiveportals.classic.travel.PortalTeleporter;

@Mixin(ServerConfigurationManager.class)
public abstract class MixinPortalTransfer {

    @Unique
    private static final String IPCLASSIC_TRANSFER = "transferPlayerToDimension(Lnet/minecraft/entity/player/EntityPlayerMP;ILnet/minecraft/world/Teleporter;)V";

    @Inject(
        method = "playerLoggedOut",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/server/management/ServerConfigurationManager;writePlayerData(Lnet/minecraft/entity/player/EntityPlayerMP;)V"),
        require = 1)
    private void ipclassic$keepSharedMount(EntityPlayerMP player, CallbackInfo ci) {
        PortalRelations.loggingOut(player);
    }

    // Keep other teleporters' HEAD and RETURN hooks paired, including Hodgepodge's findingSpawnPoint guard.
    @WrapOperation(
        method = IPCLASSIC_TRANSFER,
        remap = false,
        at = @At(
            value = "INVOKE",
            remap = false,
            target = "Lnet/minecraft/server/management/ServerConfigurationManager;transferEntityToWorld(Lnet/minecraft/entity/Entity;ILnet/minecraft/world/WorldServer;Lnet/minecraft/world/WorldServer;Lnet/minecraft/world/Teleporter;)V"))
    private void ipclassic$placeAtExit(ServerConfigurationManager manager, Entity entity, int sourceId,
        WorldServer source, WorldServer destination, Teleporter teleporter, Operation<Void> original) {
        if (teleporter instanceof PortalTeleporter portal && entity instanceof EntityPlayerMP player) {
            portal.placePlayer(player);
        } else {
            original.call(manager, entity, sourceId, source, destination, teleporter);
        }
    }

    @WrapWithCondition(
        method = "func_72375_a",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/server/management/PlayerManager;removePlayer(Lnet/minecraft/entity/player/EntityPlayerMP;)V"))
    private boolean ipclassic$removeSourceWatches(PlayerManager manager, EntityPlayerMP player) {
        return !PortalTeleporter.alreadyRemoved(manager, player);
    }

    @Inject(
        method = IPCLASSIC_TRANSFER,
        remap = false,
        at = @At(
            value = "INVOKE",
            remap = true,
            target = "Lnet/minecraft/network/NetHandlerPlayServer;setPlayerLocation(DDDFF)V"),
        require = 0)
    private void ipclassic$sendArrivalChunks(EntityPlayerMP player, int dimension, Teleporter teleporter,
        CallbackInfo ci) {
        if (teleporter instanceof PortalTeleporter portal) {
            portal.trace("watches");
            portal.sendArrivalChunks(player);
            portal.trace("beforeS08");
        }
    }
}
