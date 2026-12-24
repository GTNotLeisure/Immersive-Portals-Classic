package dev.immersiveportals.classic.mixins.early;

import net.coderbot.iris.uniforms.CommonUniforms;
import net.minecraft.client.Minecraft;

import org.joml.Vector2i;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;

import dev.immersiveportals.classic.client.render.PortalShaderView;

@Mixin(value = CommonUniforms.class, remap = false)
public abstract class MixinPortalEyeLight {

    @ModifyReturnValue(method = "getEyeBrightness", at = @At("RETURN"), require = 0)
    private static Vector2i ipclassic$eyeLight(Vector2i original) {
        var scene = PortalShaderView.environment();
        if (scene == null) return original;
        int light = scene.eyeLight();
        return new Vector2i(light & 0xffff, light >> 16);
    }

    @ModifyReturnValue(method = "isEyeInWater", at = @At("RETURN"), require = 0)
    private static int ipclassic$fluid(int original) {
        var scene = PortalShaderView.environment();
        if (scene == null) return original;
        var client = Minecraft.getMinecraft();
        return client.gameSettings.thirdPersonView == 0 && !client.renderViewEntity.isPlayerSleeping()
            ? scene.eyeFluid()
            : 0;
    }
}
