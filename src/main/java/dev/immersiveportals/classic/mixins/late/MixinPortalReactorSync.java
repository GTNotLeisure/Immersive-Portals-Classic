package dev.immersiveportals.classic.mixins.late;

import net.minecraft.inventory.Container;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import com.brandon3055.draconicevolution.common.container.ContainerDataSync;
import com.brandon3055.draconicevolution.common.tileentities.TileObjectSync;

import dev.immersiveportals.classic.compat.ReactorMenu;
import dev.immersiveportals.classic.server.PortalTileMenus;

@Mixin(value = ContainerDataSync.class, remap = false)
public abstract class MixinPortalReactorSync {

    @Inject(method = "sendObjectToClient", at = @At("HEAD"), cancellable = true)
    private void ipclassic$display(TileObjectSync tile, int key, Object value,
        CallbackInfoReturnable<Object> callback) {
        if (tile == null && (Object) this instanceof AccessorPortalReactorMenu
            && PortalTileMenus.active((Container) (Object) this, ReactorMenu.class)) callback.setReturnValue(value);
    }
}
