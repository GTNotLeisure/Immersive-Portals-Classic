package dev.immersiveportals.classic.mixins.late;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

import appeng.me.cache.PathGridCache;

@Mixin(value = PathGridCache.class, remap = false)
public interface AccessorPortalPathGrid {

    @Accessor("recalculateControllerNextTick")
    void ipclassic$controllerCheck(boolean schedule);
}
