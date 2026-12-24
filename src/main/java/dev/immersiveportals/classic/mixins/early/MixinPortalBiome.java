package dev.immersiveportals.classic.mixins.early;

import net.coderbot.iris.uniforms.BiomeUniforms;
import net.minecraft.world.biome.BiomeGenBase;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;

import dev.immersiveportals.classic.client.render.PortalShaderView;

@Mixin(value = BiomeUniforms.class, remap = false)
public abstract class MixinPortalBiome {

    @Inject(method = "getCachedBiome", at = @At("HEAD"), cancellable = true, require = 0)
    private static void ipclassic$biome(CallbackInfoReturnable<BiomeGenBase> callback) {
        var scene = PortalShaderView.environment();
        if (scene != null) callback.setReturnValue(scene.biome());
    }

    @ModifyReturnValue(method = "getBiomePrecipitation", at = @At("RETURN"), require = 0)
    private static int ipclassic$precipitation(int original) {
        var scene = PortalShaderView.environment();
        return scene == null || original == 0 ? original : scene.temperature() > 0.15f ? 1 : 2;
    }
}
