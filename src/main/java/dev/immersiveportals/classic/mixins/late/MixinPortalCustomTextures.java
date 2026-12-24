package dev.immersiveportals.classic.mixins.late;

import net.coderbot.iris.pipeline.CustomTextureManager;
import net.coderbot.iris.rendertarget.NativeImageBackedCustomTexture;
import net.coderbot.iris.shaderpack.texture.CustomTextureData;
import net.coderbot.iris.shaderpack.texture.CustomTextureData.PngData;
import net.coderbot.iris.shaderpack.texture.TextureFilteringData;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import com.gtnewhorizons.angelica.compat.mojang.NativeImage;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;

import dev.immersiveportals.classic.client.render.PortalTextureInputs;

@Mixin(value = CustomTextureManager.class, remap = false)
public abstract class MixinPortalCustomTextures {

    @WrapOperation(
        method = "createCustomTexture",
        at = @At(
            value = "NEW",
            target = "(Lcom/gtnewhorizons/angelica/compat/mojang/NativeImage;Lnet/coderbot/iris/shaderpack/texture/TextureFilteringData;)Lnet/coderbot/iris/rendertarget/NativeImageBackedCustomTexture;"),
        require = 0)
    private NativeImageBackedCustomTexture ipclassic$upload(NativeImage image, TextureFilteringData filtering,
        Operation<NativeImageBackedCustomTexture> original, CustomTextureData data) {
        if (!(data instanceof PngData file)) return original.call(image, filtering);
        return PortalTextureInputs.texture(file, image, source -> original.call(source, filtering));
    }
}
