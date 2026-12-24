package dev.immersiveportals.classic.mixins.early;

import java.nio.FloatBuffer;

import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.EntityRenderer;
import net.minecraft.client.renderer.RenderGlobal;
import net.minecraft.entity.EntityLivingBase;

import org.lwjgl.opengl.GL11;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;

import dev.immersiveportals.classic.client.PortalHandoff;
import dev.immersiveportals.classic.client.render.PortalMeshCache;
import dev.immersiveportals.classic.client.render.PortalPlayerStep;
import dev.immersiveportals.classic.client.render.PortalRenderer;

@Mixin(EntityRenderer.class)
public abstract class MixinPortalTerrain {

    @Shadow
    private float fogColorRed;

    @Shadow
    private float fogColorGreen;

    @Shadow
    private float fogColorBlue;

    @Shadow
    private FloatBuffer fogColorBuffer;

    @WrapMethod(method = "renderWorld(FJ)V")
    private void ipclassic$frame(float partialTicks, long deadline, Operation<Void> render) {
        try (var ignored = PortalMeshCache.worldFrame();
            var step = PortalPlayerStep.frame(Minecraft.getMinecraft(), partialTicks)) {
            render.call(partialTicks, deadline);
        }
    }

    @Inject(method = "updateFogColor", at = @At("RETURN"))
    private void ipclassic$primeFog(float partialTicks, CallbackInfo ci) {
        if (!PortalHandoff.firstDimensionFrame(Minecraft.getMinecraft().theWorld)) return;
        // Publish the destination's Forge-adjusted color before deferred clear passes sample the previous world's fog.
        fogColorBuffer.clear();
        fogColorBuffer.put(fogColorRed)
            .put(fogColorGreen)
            .put(fogColorBlue)
            .put(1.0F)
            .flip();
        GL11.glFog(GL11.GL_FOG_COLOR, fogColorBuffer);
    }

    @WrapOperation(
        method = "renderWorld(FJ)V",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/RenderGlobal;sortAndRender(Lnet/minecraft/entity/EntityLivingBase;ID)I"),
        require = 0)
    private int ipclassic$terrain(RenderGlobal renderer, EntityLivingBase viewer, int pass, double partialTicks,
        Operation<Integer> original) {
        PortalRenderer.beforeTerrain(pass, (float) partialTicks);
        int draws = original.call(renderer, viewer, pass, partialTicks);
        PortalRenderer.afterTerrain(pass, (float) partialTicks);
        return draws;
    }

    /*
     * The damage stage follows the native distant pass and also runs on frames with no distant renderer.
     */
    @Inject(
        method = "renderWorld(FJ)V",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/RenderGlobal;drawBlockDamageTexture(Lnet/minecraft/client/renderer/Tessellator;Lnet/minecraft/entity/EntityLivingBase;F)V",
            remap = false),
        require = 0)
    private void ipclassic$beforeDamage(float partialTicks, long deadline, CallbackInfo ci) {
        PortalRenderer.afterDistantTerrain();
    }
}
