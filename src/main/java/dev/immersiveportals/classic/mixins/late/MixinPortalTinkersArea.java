package dev.immersiveportals.classic.mixins.late;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

import tconstruct.library.tools.AOEHarvestTool;

@Mixin(value = AOEHarvestTool.class, remap = false)
public interface MixinPortalTinkersArea {

    @Invoker("getAOEToolName")
    String ipclassic$areaName();
}
