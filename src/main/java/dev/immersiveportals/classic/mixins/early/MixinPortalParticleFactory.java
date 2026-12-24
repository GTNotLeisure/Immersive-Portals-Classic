package dev.immersiveportals.classic.mixins.early;

import net.minecraft.block.Block;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.WorldClient;
import net.minecraft.client.renderer.RenderGlobal;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.world.World;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.Slice;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;

import dev.immersiveportals.classic.client.render.SceneEffects;
import dev.immersiveportals.classic.core.math.Vec3D;

@Mixin(RenderGlobal.class)
public abstract class MixinPortalParticleFactory {

    @Inject(method = "playAuxSFX", at = @At("HEAD"), cancellable = true)
    private void ipclassic$sceneEffect(EntityPlayer actor, int event, int x, int y, int z, int data,
        CallbackInfo callback) {
        if (SceneEffects.routeAuxiliary(event, x, y, z, data)) callback.cancel();
    }

    /** The scene has already checked the virtual eye. The main camera is in another coordinate system. */
    @ModifyExpressionValue(method = "doSpawnParticle", at = @At(value = "CONSTANT", args = "doubleValue=16.0"))
    private double ipclassic$sceneRadius(double radius, String name, double x, double y, double z, double vx, double vy,
        double vz) {
        return SceneEffects.radius(radius, x, y, z);
    }

    @WrapOperation(
        method = "playAuxSFX",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/client/multiplayer/WorldClient;spawnParticle(Ljava/lang/String;DDDDDD)V"))
    private void ipclassic$spawn(WorldClient world, String name, double x, double y, double z, double vx, double vy,
        double vz, Operation<Void> original) {
        var scene = SceneEffects.target();
        if (scene == null) original.call(world, name, x, y, z, vx, vy, vz);
        else SceneEffects.spawn(scene, name, x, y, z, vx, vy, vz);
    }

    @WrapOperation(
        method = "playAuxSFX",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/client/multiplayer/WorldClient;getBlock(III)Lnet/minecraft/block/Block;"))
    private Block ipclassic$impact(WorldClient world, int x, int y, int z, Operation<Block> original) {
        var scene = SceneEffects.target();
        return scene == null ? original.call(world, x, y, z) : scene.getBlock(x, y, z);
    }

    @WrapOperation(
        method = "playAuxSFX",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/client/multiplayer/WorldClient;getBlockMetadata(III)I"))
    private int ipclassic$impactMetadata(WorldClient world, int x, int y, int z, Operation<Integer> original) {
        var scene = SceneEffects.target();
        return scene == null ? original.call(world, x, y, z) : scene.getBlockMetadata(x, y, z);
    }

    @ModifyArg(
        method = "playAuxSFX",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/item/ItemDye;func_150918_a(Lnet/minecraft/world/World;IIII)V"),
        index = 0)
    private World ipclassic$growth(World world) {
        var scene = SceneEffects.target();
        return scene == null ? world : scene;
    }

    @WrapOperation(
        method = "playAuxSFX",
        slice = @Slice(from = @At(value = "CONSTANT", args = "stringValue=game.potion.smash")),
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/client/multiplayer/WorldClient;playSound(DDDLjava/lang/String;FFZ)V"))
    private void ipclassic$potion(WorldClient world, double x, double y, double z, String name, float volume,
        float pitch, boolean delayed, Operation<Void> original) {
        var scene = SceneEffects.target();
        var mc = Minecraft.getMinecraft();
        if (scene == null && (mc.thePlayer == null || mc.thePlayer.getDistanceSq(x, y, z) <= 256)) {
            original.call(world, x, y, z, name, volume, pitch, delayed);
            return;
        }
        var point = SceneEffects
            .sound(mc, (scene == null ? world : scene).provider.dimensionId, new Vec3D(x, y, z), 16);
        if (point != null) original.call(world, point.x(), point.y(), point.z(), name, volume, pitch, delayed);
    }
}
