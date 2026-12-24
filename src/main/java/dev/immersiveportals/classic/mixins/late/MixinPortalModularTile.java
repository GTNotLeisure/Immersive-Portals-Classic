package dev.immersiveportals.classic.mixins.late;

import net.minecraft.tileentity.TileEntity;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import com.cleanroommc.modularui.factory.PosGuiData;

import dev.immersiveportals.classic.compat.ModularMenus;

@Mixin(value = PosGuiData.class, remap = false)
public abstract class MixinPortalModularTile {

    @Inject(method = "getTileEntity", at = @At("HEAD"), cancellable = true)
    private void ipclassic$tile(CallbackInfoReturnable<TileEntity> callback) {
        var tile = ModularMenus.target((PosGuiData) (Object) this);
        if (tile != null) callback.setReturnValue(tile);
    }
}
