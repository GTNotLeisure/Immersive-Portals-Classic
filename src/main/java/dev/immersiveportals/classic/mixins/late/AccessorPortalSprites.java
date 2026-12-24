package dev.immersiveportals.classic.mixins.late;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

import com.gtnewhorizons.angelica.mixins.interfaces.IPatchedTextureAtlasSprite;
import com.gtnewhorizons.angelica.utils.AnimationsRenderUtils;

import it.unimi.dsi.fastutil.objects.ReferenceOpenHashSet;

@Mixin(value = AnimationsRenderUtils.SpriteCapture.class, remap = false)
public interface AccessorPortalSprites {

    @Accessor("sprites")
    public ReferenceOpenHashSet<IPatchedTextureAtlasSprite> ipclassic$sprites();
}
