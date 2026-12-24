package dev.immersiveportals.classic.mixins.late;

import java.util.List;

import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.util.Vec3;
import net.minecraft.world.World;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;

import crazypants.enderio.conduit.BlockConduitBundle;
import crazypants.enderio.conduit.RaytraceResult;
import dev.immersiveportals.classic.api.PortalContext;
import dev.immersiveportals.classic.compat.EnderConduits;
import dev.immersiveportals.classic.portal.PortalRay;

@Mixin(value = BlockConduitBundle.class, remap = false)
public abstract class MixinPortalEnderConduit {

    @Shadow
    protected abstract List<RaytraceResult> doRayTraceAll(World world, int x, int y, int z, Vec3 origin, Vec3 end,
        EntityPlayer player);

    @ModifyVariable(
        method = "doRayTraceAll(Lnet/minecraft/world/World;IIILnet/minecraft/util/Vec3;Lnet/minecraft/util/Vec3;Lnet/minecraft/entity/player/EntityPlayer;)Ljava/util/List;",
        at = @At("HEAD"),
        argsOnly = true,
        ordinal = 0,
        require = 1)
    private EntityPlayer ipclassic$viewer(EntityPlayer viewer) {
        return viewer == null ? EnderConduits.viewer() : viewer;
    }

    @Unique
    private static PortalRay ipclassic$ray(EntityPlayer player, World world, int x, int y, int z) {
        var context = PortalContext.current(player);
        return context != null && context.world() == world && context.atBlock(x, y, z) ? context.ray() : null;
    }

    @Inject(
        method = "doRayTraceAll(Lnet/minecraft/world/World;IIILnet/minecraft/entity/player/EntityPlayer;)Ljava/util/List;",
        at = @At("HEAD"),
        cancellable = true,
        require = 1)
    private void ipclassic$components(World world, int x, int y, int z, EntityPlayer player,
        CallbackInfoReturnable<List<RaytraceResult>> callback) {
        var ray = ipclassic$ray(player, world, x, y, z);
        if (ray != null) callback
            .setReturnValue(doRayTraceAll(world, x, y, z, ray.blockStart(), PortalRay.vector(ray.end()), player));
    }

    @WrapOperation(
        method = { "doRayTrace", "onBlockActivated", "func_149727_a", "removedByPlayer",
            "getSelectedBoundingBoxFromPool", "func_149633_g" },
        at = @At(
            value = "INVOKE",
            target = "Lcom/enderio/core/common/util/Util;getEyePosition(Lnet/minecraft/entity/player/EntityPlayer;)Lnet/minecraft/util/Vec3;"),
        require = 3)
    private Vec3 ipclassic$sortOrigin(EntityPlayer player, Operation<Vec3> original,
        @Local(argsOnly = true) World world, @Local(argsOnly = true, ordinal = 0) int x,
        @Local(argsOnly = true, ordinal = 1) int y, @Local(argsOnly = true, ordinal = 2) int z) {
        var ray = ipclassic$ray(player, world, x, y, z);
        return ray == null ? original.call(player) : ray.blockStart();
    }
}
