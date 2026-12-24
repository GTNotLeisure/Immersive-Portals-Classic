package dev.immersiveportals.classic.mixins.late;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

import com.gtnewhorizons.modularui.common.builder.UIInfo;

import gregtech.api.gui.modularui.GTUIInfos;

@Mixin(value = GTUIInfos.class, remap = false)
public interface AccessorPortalLegacyMachine {

    @Accessor("GTTileEntityDefaultUI")
    public static UIInfo<?, ?> ipclassic$defaultUI() {
        throw new AssertionError();
    }
}
