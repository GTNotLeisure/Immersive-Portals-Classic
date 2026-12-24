package dev.immersiveportals.classic.mixins.late;

import java.util.Map;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;

import appeng.api.networking.IGridNode;
import appeng.me.pathfinding.ControllerValidator;
import dev.immersiveportals.classic.api.PortalStructure.Cell;
import dev.immersiveportals.classic.compat.MeControllers;

@Mixin(value = ControllerValidator.class, remap = false)
public abstract class MixinPortalMeControllers {

    @Shadow
    private boolean isValid;

    @Unique
    private boolean ipclassic$started;

    @Unique
    private Map<IGridNode, Cell> ipclassic$cells;

    @Unique
    private Cell ipclassic$current;

    @Inject(method = "visitNode", at = @At("HEAD"))
    private void ipclassic$visit(IGridNode node, CallbackInfoReturnable<Boolean> callback) {
        ipclassic$current = null;
        if (!isValid || !(node.getMachine() instanceof MeControllers.Controller)) return;
        if (!ipclassic$started) {
            ipclassic$started = true;
            ipclassic$cells = MeControllers.project(node);
        }
        if (ipclassic$cells != null) {
            ipclassic$current = ipclassic$cells.get(node);
            if (ipclassic$current == null) isValid = false;
        }
    }

    @WrapOperation(
        method = "visitNode",
        at = { @At(value = "INVOKE", target = "Ljava/lang/Math;min(II)I", ordinal = 0),
            @At(value = "INVOKE", target = "Ljava/lang/Math;max(II)I", ordinal = 0) })
    private int ipclassic$x(int coordinate, int bound, Operation<Integer> original) {
        return original.call(ipclassic$current == null ? coordinate : ipclassic$current.x(), bound);
    }

    @WrapOperation(
        method = "visitNode",
        at = { @At(value = "INVOKE", target = "Ljava/lang/Math;min(II)I", ordinal = 1),
            @At(value = "INVOKE", target = "Ljava/lang/Math;max(II)I", ordinal = 1) })
    private int ipclassic$y(int coordinate, int bound, Operation<Integer> original) {
        return original.call(ipclassic$current == null ? coordinate : ipclassic$current.y(), bound);
    }

    @WrapOperation(
        method = "visitNode",
        at = { @At(value = "INVOKE", target = "Ljava/lang/Math;min(II)I", ordinal = 2),
            @At(value = "INVOKE", target = "Ljava/lang/Math;max(II)I", ordinal = 2) })
    private int ipclassic$z(int coordinate, int bound, Operation<Integer> original) {
        return original.call(ipclassic$current == null ? coordinate : ipclassic$current.z(), bound);
    }
}
