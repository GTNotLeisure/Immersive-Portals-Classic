package dev.immersiveportals.classic.mixins.late;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

import appeng.core.sync.GuiBridge;

@Mixin(value = GuiBridge.class, remap = false)
public interface AccessorPortalAeHost {

    @Accessor("tileClass")
    Class<?> ipclassic$tileClass();
}
