package dev.immersiveportals.classic.mixins.early;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.WorldClient;
import net.minecraft.client.renderer.RenderGlobal;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;

import dev.immersiveportals.classic.client.PortalHandoff;
import dev.immersiveportals.classic.client.render.PortalShaderView;
import dev.immersiveportals.classic.client.render.PortalSliceHandoff;
import dev.immersiveportals.classic.compat.Mods;
import dev.immersiveportals.classic.travel.TravelMessage;

@Mixin(RenderGlobal.class)
public abstract class MixinPortalRendererReload implements PortalShaderView.RendererReload {

    @Shadow
    private WorldClient theWorld;

    @Unique
    private WorldClient ipclassic$loadingWorld;

    @Unique
    private boolean ipclassic$reloadPending;

    @WrapMethod(method = "setWorldAndLoadRenderers")
    private void ipclassic$loadWorld(WorldClient world, Operation<Void> original) {
        WorldClient previous = ipclassic$loadingWorld;
        boolean deferred = ipclassic$reloadPending;
        var client = Minecraft.getMinecraft();
        boolean combine = world != null && previous == null
            && PortalHandoff.firstDimensionFrame(world)
            && Mods.angelicaRenderer()
            && client.renderGlobal == (Object) this
            && client.theWorld == world
            && client.func_152345_ab()
            && client.getNetHandler() instanceof TravelMessage.Receiver receiver
            && receiver.ipclassic$seamlessRespawn();
        ipclassic$loadingWorld = combine ? world : null;
        ipclassic$reloadPending = false;
        try (var slices = combine ? PortalSliceHandoff.open(theWorld, world) : null) {
            original.call(world);
            if (ipclassic$reloadPending && client.theWorld == world && theWorld == world) {
                ipclassic$reloadPending = false;
                PortalShaderView.completeReload(false);
            }
            if (slices != null && theWorld == world) slices.rendererReady();
        } finally {
            ipclassic$loadingWorld = previous;
            ipclassic$reloadPending = deferred;
        }
    }

    @Override
    public boolean ipclassic$deferReload() {
        if (ipclassic$loadingWorld == null || theWorld != ipclassic$loadingWorld
            || Minecraft.getMinecraft().theWorld != theWorld
            || !Minecraft.getMinecraft()
                .func_152345_ab())
            return false;
        ipclassic$reloadPending = true;
        return true;
    }

    @Inject(method = "loadRenderers", at = @At("RETURN"), require = 0)
    private void ipclassic$consumeReload(CallbackInfo ci) {
        if (ipclassic$reloadPending && theWorld == ipclassic$loadingWorld
            && Minecraft.getMinecraft().theWorld == theWorld) {
            ipclassic$reloadPending = false;
            PortalShaderView.completeReload(true);
        }
    }
}
