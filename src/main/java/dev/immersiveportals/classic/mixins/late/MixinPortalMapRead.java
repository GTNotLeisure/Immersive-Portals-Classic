package dev.immersiveportals.classic.mixins.late;

import java.awt.image.BufferedImage;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;

import dev.immersiveportals.classic.compat.PortalMapImages;
import dev.immersiveportals.classic.compat.PortalMapImages.Holder;
import dev.immersiveportals.classic.config.PortalConfig;
import journeymap.client.model.MapType;
import journeymap.client.model.RegionImageSet;

@Pseudo
@Mixin(targets = "dev.chunker.client.map.JourneyMapImages", remap = false)
public abstract class MixinPortalMapRead {

    @WrapOperation(
        method = "read",
        at = @At(
            value = "INVOKE",
            target = "Ljourneymap/client/model/RegionImageSet;getImage(Ljourneymap/client/model/MapType;)Ljava/awt/image/BufferedImage;"),
        require = 0)
    private static BufferedImage ipclassic$missing(RegionImageSet regions, MapType layer,
        Operation<BufferedImage> original) {
        return ipclassic$inspect(regions, layer, original);
    }

    @WrapOperation(
        method = "paint",
        at = @At(
            value = "INVOKE",
            target = "Ljourneymap/client/model/RegionImageSet;getImage(Ljourneymap/client/model/MapType;)Ljava/awt/image/BufferedImage;"),
        require = 0)
    private BufferedImage ipclassic$existing(RegionImageSet regions, MapType layer, Operation<BufferedImage> original) {
        return ipclassic$inspect(regions, layer, original);
    }

    /**
     * The importer only compares the existing layers. It submits fresh tiles through setChunkImage.
     */
    @Unique
    private static BufferedImage ipclassic$inspect(RegionImageSet regions, MapType layer,
        Operation<BufferedImage> original) {
        if (!PortalConfig.seamlessTravel || !PortalConfig.prepareDimensions
            || regions.getClass() != RegionImageSet.class
            || !(regions.getHolder(layer) instanceof Holder holder)
            || !PortalMapImages.beginRead(holder)) return original.call(regions, layer);
        try {
            return original.call(regions, layer);
        } finally {
            PortalMapImages.endRead();
        }
    }
}
