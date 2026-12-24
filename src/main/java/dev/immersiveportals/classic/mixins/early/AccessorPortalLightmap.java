package dev.immersiveportals.classic.mixins.early;

import net.minecraft.client.renderer.EntityRenderer;
import net.minecraft.entity.player.EntityPlayer;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(EntityRenderer.class)
public interface AccessorPortalLightmap {

    @Accessor("torchFlickerX")
    public float ipclassic$torchFlicker();

    @Accessor("bossColorModifier")
    public float ipclassic$bossColor();

    @Accessor("bossColorModifierPrev")
    public float ipclassic$previousBossColor();

    @Invoker("updateLightmap")
    public void ipclassic$updateLightmap(float partialTicks);

    @Invoker("getNightVisionBrightness")
    public float ipclassic$nightVision(EntityPlayer player, float partialTicks);
}
