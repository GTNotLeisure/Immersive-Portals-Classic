package dev.immersiveportals.classic.mixins.late;

import net.minecraft.entity.player.EntityPlayer;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.cleanroommc.modularui.factory.GuiData;
import com.cleanroommc.modularui.screen.ModularContainer;
import com.cleanroommc.modularui.screen.UISettings;
import com.cleanroommc.modularui.value.sync.ModularSyncManager;

import dev.immersiveportals.classic.compat.ModularMenus;

@Mixin(value = ModularContainer.class, remap = false)
public abstract class MixinPortalMachineLayout {

    /*
     * Match the full layout before registration or opening callbacks.
     */
    @Inject(method = "construct", at = @At("RETURN"))
    private void ipclassic$layout(EntityPlayer player, ModularSyncManager manager, UISettings settings, String panel,
        GuiData data, CallbackInfo callback) {
        if (data instanceof ModularMenus.Remote remote) remote.ipclassic$layout((ModularContainer) (Object) this);
    }
}
