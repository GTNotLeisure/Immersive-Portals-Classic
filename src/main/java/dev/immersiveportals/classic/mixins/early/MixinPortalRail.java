package dev.immersiveportals.classic.mixins.early;

import net.minecraft.block.BlockRailBase;
import net.minecraft.world.ChunkPosition;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;

import dev.immersiveportals.classic.server.PortalBoundaries;
import dev.immersiveportals.classic.server.PortalRails;

@Mixin(BlockRailBase.Rail.class)
public abstract class MixinPortalRail {

    @Shadow
    private World field_150660_b;
    @Shadow
    private int field_150661_c;
    @Shadow
    private int field_150658_d;
    @Shadow
    private int field_150659_e;

    /**
     * Resolves neighbor rail connection queries across portals during track shape calculation,
     * allowing straight tracks, 90-degree curves, and rotated portals to link seamlessly while
     * preventing false connections to unrelated rails behind a portal plane.
     */
    @Inject(method = { "func_150647_c", "func_150646_a" }, at = @At("HEAD"), cancellable = true)
    private void ipclassic$canConnectAcrossPortal(int nx, int ny, int nz, CallbackInfoReturnable<Boolean> cir) {
        if (!(this.field_150660_b instanceof WorldServer ws)) return;
        Boolean remote = PortalRails
            .hasRailAcross(ws, this.field_150661_c, this.field_150658_d, this.field_150659_e, nx, nz);
        if (remote != null) cir.setReturnValue(remote);
    }

    @Inject(method = "func_150654_a", at = @At("HEAD"), cancellable = true)
    private void ipclassic$keepLocalRailBehindPortal(ChunkPosition neighbor,
        CallbackInfoReturnable<BlockRailBase.Rail> cir) {
        if (!(field_150660_b instanceof WorldServer world)) return;
        // A Rail instance owns coordinates in exactly one world. The opposite end rebuilds its own shape.
        if (PortalRails.hasRailAcross(
            world,
            field_150661_c,
            field_150658_d,
            field_150659_e,
            neighbor.chunkPosX,
            neighbor.chunkPosZ) != null) cir.setReturnValue(null);
    }

    /**
     * Also resolves ascending slope rail checks (y + 1 neighbor) across portals.
     */
    @WrapOperation(
        method = { "func_150655_a", "func_150645_c" },
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/block/BlockRailBase;func_150049_b_(Lnet/minecraft/world/World;III)Z"))
    private boolean ipclassic$slopeRailAcrossPortal(World world, int nx, int ny, int nz, Operation<Boolean> original) {
        if (world instanceof WorldServer ws && ny == this.field_150658_d + 1) {
            Boolean remote = PortalRails
                .hasUpperRailAcross(ws, this.field_150661_c, this.field_150658_d, this.field_150659_e, nx, nz);
            if (remote != null) return remote;
        }
        return original.call(world, nx, ny, nz);
    }

    @Inject(method = "func_150655_a", at = @At("RETURN"))
    private void ipclassic$notifyRemoteRail(boolean powered, boolean force, CallbackInfo ci) {
        if (this.field_150660_b instanceof WorldServer ws) {
            PortalBoundaries.changed(ws, field_150661_c, field_150658_d, field_150659_e);
        }
    }
}
