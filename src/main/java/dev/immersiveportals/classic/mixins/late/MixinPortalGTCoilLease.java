package dev.immersiveportals.classic.mixins.late;

import net.minecraft.world.World;
import net.minecraft.world.WorldServer;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import dev.immersiveportals.classic.compat.GtStructures;
import gregtech.api.metatileentity.implementations.MTEMultiBlockBase;
import gregtech.common.data.GTCoilTracker;
import it.unimi.dsi.fastutil.longs.LongArrayList;

@Mixin(value = MTEMultiBlockBase.class, remap = false)
public abstract class MixinPortalGTCoilLease implements GtStructures.CoilHost {

    @Unique
    private WorldServer ipclassic$coilWorld;
    @Unique
    private LongArrayList ipclassic$remoteCoils;
    @Unique
    private GTCoilTracker.MultiCoilLease ipclassic$remoteLease;

    @Override
    public int ipclassic$localCount() {
        return ((MTEMultiBlockBase) (Object) this).mCoils.size();
    }

    @Override
    public int ipclassic$remoteCount() {
        return ipclassic$remoteCoils == null ? 0 : ipclassic$remoteCoils.size();
    }

    @Override
    public void ipclassic$captureCoils(WorldServer world, int start) {
        // The native list contains packed XYZ without dimensions. Transfer only the entries appended by this visit.
        var local = ((MTEMultiBlockBase) (Object) this).mCoils;
        int end = local.size();
        if (end <= start) return;
        if (ipclassic$remoteCoils == null) ipclassic$remoteCoils = new LongArrayList();
        ipclassic$coilWorld = world;
        ipclassic$remoteCoils.addAll(local.subList(start, end));
        local.removeElements(start, end);
    }

    @Override
    public void ipclassic$discardCoils(int start) {
        int end = ipclassic$remoteCount();
        if (end > start) ipclassic$remoteCoils.removeElements(start, end);
    }

    @Override
    public World ipclassic$coilWorld(World original, Object positions) {
        return ipclassic$coilWorld != null && positions == ipclassic$remoteCoils ? ipclassic$coilWorld : original;
    }

    @Inject(method = "tryActivateCoilLease", at = @At("RETURN"))
    private void ipclassic$startCoils(CallbackInfo callback) {
        ipclassic$refreshCoils();
    }

    @Override
    public void ipclassic$refreshCoils() {
        // Some controllers activate the native list directly in their own post-tick implementation.
        if (ipclassic$remoteCoils == null) return;
        var machine = (MTEMultiBlockBase) (Object) this;
        if (!machine.mMachine || machine.mMaxProgresstime <= 0) {
            ipclassic$releaseCoils();
            return;
        }
        if (ipclassic$remoteLease == null && ipclassic$remoteCount() > 0) {
            ipclassic$remoteLease = GTCoilTracker.activate(machine, ipclassic$remoteCoils);
        }
    }

    @Inject(method = "deactivateCoilLease", at = @At("HEAD"))
    private void ipclassic$stopCoils(CallbackInfo callback) {
        ipclassic$releaseCoils();
    }

    @Unique
    private void ipclassic$releaseCoils() {
        if (ipclassic$remoteLease != null) {
            GTCoilTracker.deactivate(ipclassic$remoteLease);
            ipclassic$remoteLease = null;
        }
    }

    @Inject(method = "clearHatches", at = @At("RETURN"))
    private void ipclassic$clearCoils(CallbackInfo callback) {
        ipclassic$clearRemoteCoils();
    }

    @Override
    public void ipclassic$clearRemoteCoils() {
        ipclassic$releaseCoils();
        ipclassic$coilWorld = null;
        ipclassic$remoteCoils = null;
    }
}
