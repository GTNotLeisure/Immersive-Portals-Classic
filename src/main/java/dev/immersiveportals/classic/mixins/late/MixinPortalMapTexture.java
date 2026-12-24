package dev.immersiveportals.classic.mixins.late;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

import journeymap.client.render.texture.TextureImpl;

@Mixin(value = TextureImpl.class, remap = false)
public interface MixinPortalMapTexture {

    @Accessor("lastImageUpdate")
    void ipclassic$loaded(long timestamp);
}
