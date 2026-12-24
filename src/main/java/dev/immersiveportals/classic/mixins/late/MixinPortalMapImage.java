package dev.immersiveportals.classic.mixins.late;

import java.awt.image.BufferedImage;
import java.awt.image.ComponentColorModel;
import java.awt.image.PixelInterleavedSampleModel;
import java.awt.image.RenderedImage;
import java.io.File;
import java.io.IOException;
import java.io.OutputStream;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;

import dev.immersiveportals.classic.client.PortalHandoff;
import dev.immersiveportals.classic.compat.PortalMapImages;
import dev.immersiveportals.classic.compat.PortalMapView;
import dev.immersiveportals.classic.config.PortalConfig;
import journeymap.client.model.ImageHolder;

@Mixin(value = ImageHolder.class, remap = false)
public abstract class MixinPortalMapImage {

    @WrapOperation(
        method = "getTexture",
        at = @At(
            value = "INVOKE",
            target = "Ljourneymap/client/io/RegionImageHandler;readRegionImage(Ljava/io/File;Z)Ljava/awt/image/BufferedImage;"),
        require = 0)
    private BufferedImage ipclassic$read(File file, boolean nullable, Operation<BufferedImage> original) {
        boolean arriving = PortalHandoff.changingDimension();
        if (arriving) {
            var cached = PortalMapImages.read(file);
            if (cached != null) return cached;
        }
        var image = original.call(file, nullable);
        if (arriving || ipclassic$standardRegion(image)) image = PortalMapImages.unpack(image);
        PortalMapImages.prepare(image);
        return image;
    }

    /*
     * Pack ordinary region reads once. Otherwise each partial update converts the entire tile under the write lock.
     */
    @Unique
    private static boolean ipclassic$standardRegion(BufferedImage image) {
        return PortalConfig.prepareDimensions && PortalConfig.seamlessTravel
            && image != null
            && image.getClass() == BufferedImage.class
            && image.getType() == BufferedImage.TYPE_4BYTE_ABGR
            && image.getWidth() == 512
            && image.getHeight() == 512
            && !image.isAlphaPremultiplied()
            && image.getRaster()
                .getParent() == null
            && image.getColorModel()
                .getClass() == ComponentColorModel.class
            && image.getSampleModel()
                .getClass() == PixelInterleavedSampleModel.class
            && image.getPropertyNames() == null;
    }

    @WrapOperation(
        method = "writeImageToFile()V",
        at = @At(
            value = "INVOKE",
            target = "Ljavax/imageio/ImageIO;write(Ljava/awt/image/RenderedImage;Ljava/lang/String;Ljava/io/OutputStream;)Z"),
        require = 0)
    private boolean ipclassic$write(RenderedImage image, String format, OutputStream output,
        Operation<Boolean> original) throws IOException {
        if (!PortalMapView.flushing()) return original.call(image, format, output);
        try {
            return PortalMapImages.write(image, format, output) || original.call(image, format, output);
        } catch (IOException | RuntimeException | Error failure) {
            /*
             * Release the stream on a failed write before JourneyMap deletes the file and retries.
             */
            try {
                output.close();
            } catch (IOException | RuntimeException | Error cleanup) {
                if (cleanup != failure) failure.addSuppressed(cleanup);
            }
            throw failure;
        }
    }
}
