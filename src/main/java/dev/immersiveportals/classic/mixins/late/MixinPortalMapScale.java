package dev.immersiveportals.classic.mixins.late;

import java.lang.ref.WeakReference;

import net.minecraft.client.Minecraft;

import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;

import dev.immersiveportals.classic.compat.PortalMapTiles.RegionHolder;
import dev.immersiveportals.classic.config.PortalConfig;
import journeymap.client.model.ImageHolder;
import journeymap.client.model.MapType;
import journeymap.client.model.RegionImageSet;
import journeymap.client.render.map.TileDrawStep;

@Mixin(value = TileDrawStep.class, remap = false)
public abstract class MixinPortalMapScale {

    @Shadow
    @Final
    private boolean highQuality;

    @Unique
    private WeakReference<RegionImageSet> ipclassic$region;

    @Unique
    private WeakReference<ImageHolder> ipclassic$holder;

    /*
     * Resolve the live region first. A background import may hold its monitor while loading a different layer.
     */
    @WrapOperation(
        method = "getRegionTextureHolder",
        at = @At(
            value = "INVOKE",
            target = "Ljourneymap/client/model/RegionImageSet;getHolder(Ljourneymap/client/model/MapType;)Ljourneymap/client/model/ImageHolder;"),
        require = 0)
    private ImageHolder ipclassic$textureHolder(RegionImageSet regions, MapType layer,
        Operation<ImageHolder> original) {
        if (!PortalConfig.seamlessTravel || !PortalConfig.prepareDimensions
            || regions.getClass() != RegionImageSet.class
            || layer == null
            || layer.getClass() != MapType.class
            || !Minecraft.getMinecraft()
                .func_152345_ab())
            return original.call(regions, layer);
        if (ipclassic$region != null && ipclassic$region.get() == regions) {
            var known = ipclassic$holder.get();
            if (known instanceof RegionHolder cached && cached.ipclassic$displays(layer)) return known;
        }
        var holder = original.call(regions, layer);
        ipclassic$region = null;
        ipclassic$holder = null;
        if (holder instanceof RegionHolder cached && holder.getClass() == ImageHolder.class
            && cached.ipclassic$displays(layer)) {
            ipclassic$holder = new WeakReference<>(holder);
            ipclassic$region = new WeakReference<>(regions);
        }
        return holder;
    }

    /*
     * At zoom zero the constructor requests a scaled copy even though draw always uses the original region.
     */
    @WrapOperation(
        method = "<init>",
        at = @At(value = "INVOKE", target = "Ljourneymap/client/render/map/TileDrawStep;updateScaledTexture()Z"),
        require = 0)
    private boolean ipclassic$initializeScale(TileDrawStep step, Operation<Boolean> original) {
        if (!highQuality && PortalConfig.prepareDimensions
            && PortalConfig.seamlessTravel
            && step.getClass() == TileDrawStep.class
            && Integer.valueOf(0)
                .equals(step.getZoom()))
            return false;
        return original.call(step);
    }
}
