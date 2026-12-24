package dev.immersiveportals.classic.mixins.late;

import java.awt.image.BufferedImage;
import java.nio.file.Path;
import java.util.concurrent.locks.ReentrantLock;

import net.minecraft.world.storage.IThreadedFileIO;

import org.objectweb.asm.Opcodes;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;

import dev.immersiveportals.classic.compat.PortalMapImages;
import dev.immersiveportals.classic.compat.PortalMapTiles;
import dev.immersiveportals.classic.compat.PortalMapView;
import journeymap.client.model.ImageHolder;
import journeymap.client.model.MapType;
import journeymap.client.render.texture.TextureImpl;

@Mixin(value = ImageHolder.class, remap = false)
public abstract class MixinPortalMapHolder implements PortalMapImages.Holder, PortalMapTiles.RegionHolder {

    @Shadow
    @Final
    private MapType mapType;

    @Shadow
    @Final
    private Path imagePath;

    @Shadow
    @Final
    private int imageSize;

    @Shadow
    @Final
    private ReentrantLock writeLock;

    @Shadow
    private boolean blank;

    @Shadow
    private boolean dirty;

    @Shadow
    private boolean partialUpdate;

    @Shadow
    private volatile TextureImpl texture;

    @Unique
    private volatile boolean ipclassic$shared;

    @Unique
    private volatile boolean ipclassic$released;

    @Unique
    private boolean ipclassic$preparedClean;

    @Unique
    private long ipclassic$lastSave;

    @Unique
    private long ipclassic$lastSnapshot;

    @Inject(method = "<init>", at = @At("RETURN"))
    private void ipclassic$observe(CallbackInfo callback) {
        if (imageSize == 512) PortalMapImages.observe(this);
    }

    @Override
    public boolean ipclassic$displays(MapType layer) {
        var current = texture;
        return current != null && !current.isDefunct() && mapType.equals(layer) && !ipclassic$released;
    }

    /*
     * An asynchronous reader can recreate a texture after the owning region has cleared its holders.
     */
    @Inject(method = "clear()V", at = @At("HEAD"))
    private void ipclassic$retire(CallbackInfo callback) {
        ipclassic$released = true;
    }

    @Override
    public boolean ipclassic$prime(boolean bound) {
        if (!writeLock.tryLock()) return false;
        try {
            if (ipclassic$released || !dirty || blank || texture == null || texture.isBound() != bound) return false;
            var image = texture.getImage();
            if (ipclassic$shared || partialUpdate) return PortalMapImages.primeShared(image);
            if (ipclassic$lastSave != 0 && System.nanoTime() - ipclassic$lastSave < 3_000_000_000L)
                return PortalMapImages.prime(image);
            return PortalMapImages.prime(image, this);
        } finally {
            writeLock.unlock();
        }
    }

    @Override
    public void ipclassic$save(PortalMapImages.Region expected) {
        if (!writeLock.tryLock()) return;
        try {
            if (!ipclassic$released && dirty
                && !blank
                && !partialUpdate
                && !ipclassic$shared
                && texture != null
                && PortalMapImages.current(texture.getImage(), expected)) {
                ipclassic$lastSave = System.nanoTime();
                ((IThreadedFileIO) (Object) this).writeNextIO();
            }
        } finally {
            writeLock.unlock();
        }
    }

    /*
     * RegionImageSet hands the painter a writable subimage before partialUpdate is set.
     */
    @WrapMethod(method = "getImage()Ljava/awt/image/BufferedImage;")
    private BufferedImage ipclassic$share(Operation<BufferedImage> original) {
        writeLock.lock();
        try {
            if (PortalMapImages.readOnly(this)) return original.call();
            var image = original.call();
            ipclassic$shared = true;
            PortalMapImages.changing(image);
            return image;
        } finally {
            writeLock.unlock();
        }
    }

    @WrapMethod(method = "setImage(Ljava/awt/image/BufferedImage;)V")
    private void ipclassic$replace(BufferedImage image, Operation<Void> original) {
        writeLock.lock();
        try {
            ipclassic$shared = true;
            if (texture != null) PortalMapImages.changing(texture.getImage());
            PortalMapImages.changing(image);
            original.call(image);
            ipclassic$preparedClean = false;
        } finally {
            writeLock.unlock();
        }
    }

    @Inject(
        method = "partialImageUpdate",
        at = @At(
            value = "INVOKE",
            target = "Ljourneymap/client/render/texture/TextureImpl;getImage()Ljava/awt/image/BufferedImage;"))
    private void ipclassic$beginUpdate(CallbackInfo callback) {
        /*
         * The painter holds the write lock here. Each edit invalidates the last copy without exposing the raster.
         */
        PortalMapImages.changing(texture.getImage());
    }

    /*
     * A stopped mapper can miss finishPartialImageUpdates. Restore the dirty flag after its first completed edit.
     */
    @Inject(
        method = "partialImageUpdate(Ljava/awt/image/BufferedImage;II)V",
        at = @At(
            value = "FIELD",
            target = "Ljourneymap/client/model/ImageHolder;blank:Z",
            opcode = Opcodes.PUTFIELD,
            shift = At.Shift.AFTER),
        require = 0)
    private void ipclassic$commitUpdate(CallbackInfo callback) {
        if (!ipclassic$preparedClean) return;
        ipclassic$preparedClean = false;
        if (!ipclassic$released) dirty = true;
    }

    @Inject(
        method = "finishPartialImageUpdates",
        at = @At(
            value = "INVOKE",
            target = "Ljourneymap/client/render/texture/TextureImpl;setImage(Ljava/awt/image/BufferedImage;Z)V",
            shift = At.Shift.AFTER))
    private void ipclassic$finishUpdate(CallbackInfo callback) {
        ipclassic$shared = false;
        ipclassic$lastSnapshot = PortalMapImages.refresh(texture.getImage(), ipclassic$lastSnapshot);
    }

    @Inject(method = "writeImageToFile()V", at = @At("HEAD"), cancellable = true)
    private void ipclassic$skipIdenticalWrite(CallbackInfo callback) {
        if (texture != null && PortalMapView.flushing()
            && PortalMapImages.unchanged(texture.getImage(), imagePath, ipclassic$shared, partialUpdate)) {
            dirty = false;
            ipclassic$written();
            callback.cancel();
        }
    }

    @Inject(method = "writeImageToFile()V", at = @At("RETURN"))
    private void ipclassic$completed(CallbackInfo callback) {
        if (!dirty && texture != null) ipclassic$written();
    }

    @Unique
    private void ipclassic$written() {
        /*
         * The painter may commit after the first flush, so the cache purge must save late edits.
         */
        ipclassic$preparedClean = PortalMapView.flushing();
        PortalMapImages.written(texture.getImage());
    }

    @WrapWithCondition(
        method = "clear()V",
        at = @At(
            value = "INVOKE",
            target = "Ljourneymap/client/task/main/ExpireTextureTask;queue(Ljourneymap/client/render/texture/TextureImpl;)V"))
    private boolean ipclassic$release(TextureImpl departing) {
        return dirty || partialUpdate
            || ipclassic$shared
            || !PortalMapTiles.retain(imagePath, mapType, departing, blank);
    }

    @Inject(method = "getTexture", at = @At("HEAD"), cancellable = true)
    private void ipclassic$restore(CallbackInfoReturnable<TextureImpl> callback) {
        if (texture != null || imageSize != 512 || !PortalMapTiles.active()) return;
        var tile = PortalMapTiles.take(imagePath, mapType);
        if (tile == null) return;
        var restored = tile.texture();
        if (!(restored instanceof MixinPortalMapTexture age)) {
            restored.queueForDeletion();
            return;
        }
        age.ipclassic$loaded(System.currentTimeMillis());
        blank = tile.blank();
        dirty = !blank;
        texture = restored;
        callback.setReturnValue(restored);
    }
}
