package dev.immersiveportals.classic.mixins.late;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;

import dev.immersiveportals.classic.compat.PortalMapSettings;
import dev.immersiveportals.classic.compat.PortalMapTiles;
import dev.immersiveportals.classic.compat.PortalMapView;
import journeymap.client.JourneymapClient;
import journeymap.client.model.RegionImageCache;
import journeymap.client.properties.PropertiesBase;
import journeymap.client.ui.minimap.MiniMap;

@Mixin(value = JourneymapClient.class, remap = false)
public abstract class MixinPortalMapClient {

    @Inject(method = "stopMapping", at = @At("HEAD"))
    private void ipclassic$stop(CallbackInfo callback) {
        PortalMapView.stopped();
    }

    @WrapOperation(
        method = "stopMapping",
        at = @At(value = "INVOKE", target = "Ljourneymap/client/model/RegionImageCache;flushToDisk(Z)V"),
        require = 0)
    private void ipclassic$flush(RegionImageCache cache, boolean async, Operation<Void> original) {
        boolean moving = !async && PortalMapView.startFlush();
        try {
            original.call(cache, async);
        } finally {
            if (moving) PortalMapView.endFlush();
        }
    }

    @WrapMethod(method = "loadConfigProperties()V")
    private void ipclassic$readSettings(Operation<Void> original) {
        boolean moving = PortalMapSettings.begin();
        try {
            original.call();
        } finally {
            if (moving) PortalMapSettings.end();
        }
    }

    @WrapOperation(
        method = "loadConfigProperties()V",
        at = @At(
            value = "INVOKE",
            target = "Ljourneymap/client/properties/PropertiesBase;reload(Ljourneymap/client/properties/PropertiesBase;Ljava/lang/Class;)Ljourneymap/client/properties/PropertiesBase;"),
        require = 0)
    private PropertiesBase ipclassic$reloadSettings(PropertiesBase previous, Class<?> type,
        Operation<PropertiesBase> original) {
        return PortalMapSettings.reuse(previous, type) ? previous : original.call(previous, type);
    }

    @WrapMethod(method = "reset()V")
    private void ipclassic$moveMap(Operation<Void> original) {
        boolean moving = PortalMapTiles.begin();
        boolean success = false;
        try {
            original.call();
            success = true;
        } finally {
            if (moving) PortalMapTiles.finish(success);
        }
    }

    // UIManager.reset immediately resets this same minimap with the newly loaded properties.
    @WrapWithCondition(
        method = "reset()V",
        at = @At(value = "INVOKE", target = "Ljourneymap/client/ui/minimap/MiniMap;reset()V"))
    private boolean ipclassic$resetOnce(MiniMap minimap) {
        return !PortalMapTiles.active();
    }
}
