package dev.immersiveportals.classic.mixins.early;

import java.util.List;

import net.minecraft.client.particle.EffectRenderer;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(EffectRenderer.class)
public interface AccessorPortalEffects {

    @Accessor("fxLayers")
    List[] ipclassic$fxLayers();
}
