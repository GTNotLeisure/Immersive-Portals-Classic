package dev.immersiveportals.classic.mixins.late;

import net.minecraft.world.World;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import com.cleanroommc.modularui.factory.GuiData;
import com.cleanroommc.modularui.factory.PosGuiData;

import dev.immersiveportals.classic.compat.ModularMenus;

@Mixin(value = GuiData.class, remap = false)
public abstract class MixinPortalModularWorld {

    @Inject(method = "getWorld", at = @At("HEAD"), cancellable = true)
    private void ipclassic$world(CallbackInfoReturnable<World> callback) {
        if (!((Object) this instanceof PosGuiData data)) return;
        var tile = ModularMenus.target(data);
        if (tile != null) callback.setReturnValue(tile.getWorldObj());
    }
}
