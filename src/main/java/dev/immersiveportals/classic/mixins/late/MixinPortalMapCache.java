package dev.immersiveportals.classic.mixins.late;

import net.minecraft.client.Minecraft;
import net.minecraft.world.storage.ThreadedFileIOBase;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;

import dev.immersiveportals.classic.client.PortalHandoff;
import dev.immersiveportals.classic.config.PortalConfig;
import dev.immersiveportals.classic.mixins.early.AccessorFileIo;
import journeymap.client.model.ImageHolder;
import journeymap.client.model.RegionImageCache;

@Mixin(value = RegionImageCache.class, remap = false)
public abstract class MixinPortalMapCache {

    @WrapWithCondition(
        method = "flushToDisk(Z)V",
        at = @At(
            value = "INVOKE",
            remap = true,
            target = "Lnet/minecraft/world/storage/ThreadedFileIOBase;waitForFinish()V"),
        require = 0)
    private boolean ipclassic$waitForMaps(ThreadedFileIOBase io) throws InterruptedException {
        if (!PortalConfig.prepareDimensions || !PortalConfig.seamlessTravel
            || !PortalHandoff.changingDimension()
            || !Minecraft.getMinecraft()
                .func_152345_ab()
            || !(io instanceof AccessorFileIo access)) return true;
        // The global wait includes unrelated region saves from the integrated server. The IO thread
        // retains each map entry until writeNextIO has returned false, including all lock retries.
        while (ipclassic$pending(access)) Thread.sleep(2L);
        return false;
    }

    private static boolean ipclassic$pending(AccessorFileIo access) {
        // 5.2.23 queues only ImageHolder. Synchronize on the vanilla list for a short scan, never during the wait.
        var queue = access.ipclassic$queue();
        synchronized (queue) {
            for (var entry : queue) {
                if (entry instanceof ImageHolder) return true;
            }
        }
        return false;
    }
}
