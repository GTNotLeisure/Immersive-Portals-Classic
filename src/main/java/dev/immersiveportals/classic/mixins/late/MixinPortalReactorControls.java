package dev.immersiveportals.classic.mixins.late;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import com.brandon3055.draconicevolution.common.container.ContainerDataSync;
import com.brandon3055.draconicevolution.common.tileentities.TileObjectSync;

import dev.immersiveportals.classic.client.MenuWorld;
import dev.immersiveportals.classic.client.PortalTileView;
import dev.immersiveportals.classic.compat.ReactorMenu;

@Mixin(value = ContainerDataSync.class, remap = false)
public abstract class MixinPortalReactorControls {

    @Inject(method = "sendObjectToServer", at = @At("HEAD"), cancellable = true)
    private void ipclassic$button(TileObjectSync tile, int key, Object value, CallbackInfoReturnable<Object> callback) {
        if (tile != null || !((Object) this instanceof AccessorPortalReactorMenu menu)
            || !(menu.ipclassic$core()
                .getWorldObj() instanceof MenuWorld))
            return;
        callback.setReturnValue(value);
        if (key == 20 && value instanceof Integer button
            && button >= 0
            && button < 3
            && menu.ipclassic$viewer().openContainer == (Object) this
            && PortalTileView.adapter(menu.ipclassic$core()) instanceof ReactorMenu)
            PortalTileView.configure(key, button);
    }
}
