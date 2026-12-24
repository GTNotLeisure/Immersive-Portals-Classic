package dev.immersiveportals.classic.mixins.early;

import net.minecraft.client.multiplayer.WorldClient;
import net.minecraft.entity.Entity;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;

import dev.immersiveportals.classic.client.render.PortalRenderAccess;

@Mixin(WorldClient.class)
public abstract class MixinPortalSceneLookup {

    /*
     * WorldClient gives the local player priority over its ID table. Resolve only the active scene's ID here.
     */
    @Inject(method = "getEntityByID", at = @At("HEAD"), cancellable = true)
    private void ipclassic$sceneEntity(int id, CallbackInfoReturnable<Entity> result) {
        var world = PortalRenderAccess.snapshot(this);
        if (world != null) result.setReturnValue(world.getEntityByID(id));
    }

    /*
     * Replacing a live ID removes the previous entity. A nested spawn must never remove a scene proxy.
     */
    @WrapMethod(method = "addEntityToWorld")
    private void ipclassic$liveSpawn(int id, Entity entity, Operation<Void> original) {
        try (var ignored = PortalRenderAccess.enter((WorldClient) (Object) this)) {
            original.call(id, entity);
        }
    }
}
