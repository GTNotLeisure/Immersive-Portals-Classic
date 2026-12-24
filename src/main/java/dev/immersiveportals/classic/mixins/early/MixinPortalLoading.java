package dev.immersiveportals.classic.mixins.early;

import net.minecraft.client.LoadingScreenRenderer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.audio.SoundHandler;
import net.minecraft.client.entity.EntityClientPlayerMP;
import net.minecraft.client.multiplayer.PlayerControllerMP;
import net.minecraft.client.multiplayer.WorldClient;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.stats.StatFileWriter;
import net.minecraft.world.World;

import org.objectweb.asm.Opcodes;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;

import dev.immersiveportals.classic.client.PortalTravelGui;
import dev.immersiveportals.classic.compat.roxy.RoxyShaderWarmup;
import dev.immersiveportals.classic.compat.roxy.RoxyWorldPreparation;
import dev.immersiveportals.classic.travel.TravelMessage;

@Mixin(Minecraft.class)
public abstract class MixinPortalLoading {

    @Unique
    private static final String IPCLASSIC_LOAD_WORLD = "loadWorld(Lnet/minecraft/client/multiplayer/WorldClient;Ljava/lang/String;)V";

    @Inject(method = "shutdownMinecraftApplet", at = @At("HEAD"), require = 0)
    private void ipclassic$finishTerrainSaves(CallbackInfo ci) {
        RoxyShaderWarmup.shutdown();
        RoxyWorldPreparation.disconnect();
    }

    @Unique
    private boolean ipclassic$ordinaryLoad() {
        return !(Minecraft.getMinecraft()
            .getNetHandler() instanceof TravelMessage.Receiver receiver) || !receiver.ipclassic$seamlessRespawn();
    }

    /*
     * The retained player joins once in setDimensionAndSpawnPlayer, after binding to the new world.
     */
    @WrapOperation(
        method = IPCLASSIC_LOAD_WORLD,
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/client/multiplayer/WorldClient;spawnEntityInWorld(Lnet/minecraft/entity/Entity;)Z"))
    private boolean ipclassic$skipTemporaryJoin(WorldClient world, Entity entity, Operation<Boolean> original) {
        return entity instanceof EntityClientPlayerMP player && PortalTravelGui.carrying(player, player.openContainer)
            || original.call(world, entity);
    }

    @WrapWithCondition(
        method = "setDimensionAndSpawnPlayer(I)V",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/client/multiplayer/WorldClient;removeEntity(Lnet/minecraft/entity/Entity;)V"))
    private boolean ipclassic$removeTemporaryPlayer(WorldClient world, Entity entity) {
        return !(entity instanceof EntityClientPlayerMP player)
            || !PortalTravelGui.carrying(player, player.openContainer);
    }

    /*
     * Native slots, inventory wrappers and widget managers share the live window's original player.
     */
    @WrapOperation(
        method = "setDimensionAndSpawnPlayer(I)V",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/client/multiplayer/PlayerControllerMP;func_147493_a(Lnet/minecraft/world/World;Lnet/minecraft/stats/StatFileWriter;)Lnet/minecraft/client/entity/EntityClientPlayerMP;"))
    private EntityClientPlayerMP ipclassic$carryWindow(PlayerControllerMP controller, World world, StatFileWriter stats,
        Operation<EntityClientPlayerMP> original) {
        var client = Minecraft.getMinecraft();
        var player = client.thePlayer;
        if (player == null || world != client.theWorld || !PortalTravelGui.carrying(player, player.openContainer))
            return original.call(controller, world, stats);
        player.setWorld(world);
        player.addedToChunk = false;
        return player;
    }

    // Hodgepodge samples the camera on its biome fog worker while vanilla replaces the world.
    @WrapWithCondition(
        method = { IPCLASSIC_LOAD_WORLD, "setDimensionAndSpawnPlayer(I)V" },
        at = @At(
            value = "FIELD",
            target = "Lnet/minecraft/client/Minecraft;renderViewEntity:Lnet/minecraft/entity/EntityLivingBase;",
            opcode = Opcodes.PUTFIELD,
            ordinal = 0),
        require = 0)
    private boolean ipclassic$keepCamera(Minecraft client, EntityLivingBase next) {
        return next != null || ipclassic$ordinaryLoad();
    }

    @WrapWithCondition(
        method = IPCLASSIC_LOAD_WORLD,
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/client/LoadingScreenRenderer;resetProgressAndMessage(Ljava/lang/String;)V"),
        require = 0)
    private boolean ipclassic$showLoadingScreen(LoadingScreenRenderer renderer, String message) {
        return ipclassic$ordinaryLoad();
    }

    @WrapWithCondition(
        method = IPCLASSIC_LOAD_WORLD,
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/client/LoadingScreenRenderer;resetProgresAndWorkingMessage(Ljava/lang/String;)V"),
        require = 0)
    private boolean ipclassic$showLoadingMessage(LoadingScreenRenderer renderer, String message) {
        return ipclassic$ordinaryLoad();
    }

    @WrapWithCondition(
        method = IPCLASSIC_LOAD_WORLD,
        at = @At(value = "INVOKE", target = "Ljava/lang/System;gc()V", remap = false),
        require = 0)
    private boolean ipclassic$collectOnWorldUnload() {
        return ipclassic$ordinaryLoad();
    }

    @WrapWithCondition(
        method = IPCLASSIC_LOAD_WORLD,
        at = @At(value = "INVOKE", target = "Lnet/minecraft/client/audio/SoundHandler;stopSounds()V"),
        require = 0)
    private boolean ipclassic$keepSoundsOnSeamlessTransfer(SoundHandler handler) {
        return ipclassic$ordinaryLoad();
    }
}
