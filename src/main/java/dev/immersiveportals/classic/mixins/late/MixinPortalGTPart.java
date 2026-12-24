package dev.immersiveportals.classic.mixins.late;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import dev.immersiveportals.classic.compat.GtStructures;
import gregtech.api.interfaces.metatileentity.IMetaTileEntity;
import gregtech.api.metatileentity.BaseMetaTileEntity;
import gregtech.api.metatileentity.MetaTileEntity;

@Mixin(value = BaseMetaTileEntity.class, remap = false)
public abstract class MixinPortalGTPart implements GtStructures.Part {

    @Unique
    private long ipclassic$generation;

    @Override
    public long ipclassic$partVersion() {
        return ipclassic$generation;
    }

    @Inject(method = "doPreTick", at = @At("HEAD"))
    private void ipclassic$checkBeforeWork(CallbackInfo callback) {
        var base = (BaseMetaTileEntity) (Object) this;
        var structure = GtStructures.Controller.of(base.getMetaTileEntity());
        if (structure != null) structure.beforeTick(base);
    }

    @Inject(method = "doPostTick", at = @At("RETURN"))
    private void ipclassic$finishWork(CallbackInfo callback) {
        var base = (BaseMetaTileEntity) (Object) this;
        if (base.getMetaTileEntity() instanceof GtStructures.CoilHost host && !base.getWorldObj().isRemote)
            host.ipclassic$refreshCoils();
    }

    /*
     * Some addon controllers implement removal and unloading without calling their parent.
     */
    @Inject(method = "onUnload", at = @At("HEAD"))
    private void ipclassic$unload(CallbackInfo callback) {
        var base = (BaseMetaTileEntity) (Object) this;
        ipclassic$release(base, base.getMetaTileEntity());
    }

    /*
     * A new controller can reuse the tile and numerical ID. Reasserting the current binding is a no-op.
     */
    @Inject(method = "setMetaTileEntity", at = @At("HEAD"))
    private void ipclassic$detach(IMetaTileEntity replacement, CallbackInfo callback) {
        if (replacement != null && !(replacement instanceof MetaTileEntity)) return;
        var base = (BaseMetaTileEntity) (Object) this;
        var current = base.getMetaTileEntity();
        if (current == replacement) return;
        ipclassic$release(base, current);
        ipclassic$generation++;
    }

    @Unique
    private static void ipclassic$release(BaseMetaTileEntity base, IMetaTileEntity current) {
        if (current == null || current.getBaseMetaTileEntity() != base) return;
        var structure = GtStructures.Controller.of(current);
        if (structure != null) structure.unload();
    }
}
