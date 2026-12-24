package dev.immersiveportals.classic.mixins.early;

import net.minecraft.util.MovingObjectPosition;
import net.minecraft.util.Vec3;
import net.minecraft.world.World;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import dev.immersiveportals.classic.client.render.PortalCameraTrace;

@Mixin(World.class)
public abstract class MixinPortalCameraTrace {

    @Inject(method = "func_147447_a", at = @At("HEAD"), cancellable = true)
    private void ipclassic$cameraTrace(Vec3 from, Vec3 to, boolean liquids, boolean solid, boolean miss,
        CallbackInfoReturnable<MovingObjectPosition> callback) {
        var world = (World) (Object) this;
        if (!world.isRemote) return;
        var scope = PortalCameraTrace.current(world);
        if (scope != null && scope.project(from, to, liquids, solid, miss)) callback.setReturnValue(scope.result());
    }
}
