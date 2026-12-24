package dev.immersiveportals.classic.mixins.late;

import java.util.List;

import net.minecraft.tileentity.TileEntity;
import net.minecraftforge.common.DimensionManager;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import dev.immersiveportals.classic.compat.LivePortalLinks;
import dev.immersiveportals.classic.compat.SGCraftPortals;
import gcewing.sg.SGLocation;
import gcewing.sg.SGState;
import gcewing.sg.tileentities.SGBaseTE;

@Mixin(value = SGBaseTE.class, remap = false)
public abstract class MixinPortalSGCraftGate implements SGCraftPortals.Endpoint {

    @Shadow
    private boolean isInitiator;

    @Shadow
    private static boolean oneWayTravel;

    @Shadow
    private SGLocation connectedLocation;

    @Shadow
    private List<?> trackedEntities;

    @Override
    public TileEntity ipclassic$connectedGate() {
        if (connectedLocation == null || connectedLocation.pos == null) return null;
        var world = DimensionManager.getWorld(connectedLocation.dimension);
        var pos = connectedLocation.pos;
        return world == null || !world.blockExists(pos.x, pos.y, pos.z) ? null
            : world.getTileEntity(pos.x, pos.y, pos.z);
    }

    @Override
    public boolean ipclassic$initiator() {
        return isInitiator;
    }

    @Inject(method = "checkForEntitiesInPortal", at = @At("HEAD"), cancellable = true)
    private void ipclassic$deferStargateTeleport(CallbackInfo ci) {
        if (SGCraftPortals.sync((SGBaseTE) (Object) this, isInitiator, !oneWayTravel)) {
            trackedEntities.clear();
            ci.cancel();
        }
    }

    @Inject(method = "enterState", at = @At("RETURN"))
    private void ipclassic$syncState(SGState state, int timeout, CallbackInfo ci) {
        SGCraftPortals.sync((SGBaseTE) (Object) this, isInitiator, !oneWayTravel);
    }

    @Inject(method = "irisUpdate", at = @At("RETURN"))
    private void ipclassic$closeIris(CallbackInfo ci) {
        var gate = (SGBaseTE) (Object) this;
        if (gate.getWorldObj() != null && !gate.getWorldObj().isRemote && gate.irisIsClosed())
            LivePortalLinks.remove(gate);
    }

    @Inject(method = "invalidate", at = @At("HEAD"), remap = true)
    private void ipclassic$removeStargatePortal(CallbackInfo ci) {
        var gate = (SGBaseTE) (Object) this;
        if (gate.getWorldObj() != null && !gate.getWorldObj().isRemote) LivePortalLinks.remove(gate);
    }
}
