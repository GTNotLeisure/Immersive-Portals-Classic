package dev.immersiveportals.classic.mixins.early;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.WorldClient;
import net.minecraft.client.renderer.EntityRenderer;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;

import dev.immersiveportals.classic.client.render.PortalRainColumns;
import dev.immersiveportals.classic.client.render.PortalWeather;

@Mixin(EntityRenderer.class)
public abstract class MixinPortalWeather implements PortalWeather.Clock {

    @Shadow
    private Minecraft mc;

    @Shadow
    private int rendererUpdateCount;

    @Override
    public int ipclassic$weatherTicks() {
        return rendererUpdateCount;
    }

    @WrapMethod(method = "renderRainSnow(F)V")
    private void ipclassic$weather(float partialTicks, Operation<Void> render) {
        try (var columns = PortalRainColumns.open(mc, false)) {
            render.call(partialTicks);
            if (columns != null) columns.draw(mc, partialTicks);
        }
    }

    @WrapOperation(
        method = "renderRainSnow(F)V",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/client/multiplayer/WorldClient;getPrecipitationHeight(II)I"),
        require = 0)
    private int ipclassic$height(WorldClient world, int x, int z, Operation<Integer> height) {
        return PortalRainColumns.height(x, z, height.call(world, x, z));
    }

    @WrapOperation(
        method = "addRainParticles",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/client/multiplayer/WorldClient;getPrecipitationHeight(II)I",
            ordinal = 0),
        require = 0)
    private int ipclassic$impact(WorldClient world, int x, int z, Operation<Integer> height) {
        return PortalRainColumns.impact(x, z, height.call(world, x, z));
    }

    @WrapMethod(method = "addRainParticles")
    private void ipclassic$splashes(Operation<Void> particles) {
        try (var columns = PortalRainColumns.open(mc, true)) {
            particles.call();
            if (columns != null) columns.splashes(mc, rendererUpdateCount);
        }
    }
}
