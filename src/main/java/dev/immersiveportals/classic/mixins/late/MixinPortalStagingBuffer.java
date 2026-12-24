package dev.immersiveportals.classic.mixins.late;

import java.util.List;

import org.embeddedt.embeddium.impl.gl.arena.staging.MappedStagingBuffer;
import org.embeddedt.embeddium.impl.gl.device.CommandList;
import org.embeddedt.embeddium.impl.gl.device.RenderDevice;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;

import dev.immersiveportals.classic.client.render.PortalSliceHandoff;

@Mixin(value = MappedStagingBuffer.class, remap = false)
public abstract class MixinPortalStagingBuffer implements PortalSliceHandoff.Upload {

    @Shadow
    @Final
    private List<?> pendingCopies;

    @Shadow
    public abstract void delete(CommandList commands);

    @Override
    public boolean ipclassic$flushed() {
        return pendingCopies.isEmpty();
    }

    @Override
    public void ipclassic$releaseUpload() {
        RenderDevice.enterManagedCode();
        try (var commands = RenderDevice.INSTANCE.createCommandList()) {
            delete(commands);
        } finally {
            RenderDevice.exitManagedCode();
        }
    }
}
