package dev.immersiveportals.classic.mixins.late;

import java.util.List;

import net.minecraft.item.ItemStack;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;

import dev.immersiveportals.classic.compat.GtOffsetScan;
import dev.immersiveportals.classic.compat.GtStructures;
import gregtech.api.interfaces.tileentity.IGregTechTileEntity;
import gregtech.api.metatileentity.implementations.MTEMultiBlockBase;
import gregtech.api.structure.error.StructureError;
import gregtech.api.structure.error.StructureErrorRegistry;

@Mixin(value = MTEMultiBlockBase.class, remap = false)
public abstract class MixinPortalGTStructureTick implements GtStructures.Controller {

    @Unique
    private GtStructures ipclassic$scan;

    @Override
    public GtStructures ipclassic$structure() {
        return ipclassic$scan;
    }

    @Override
    public GtStructures ipclassic$ensureStructure() {
        if (ipclassic$scan == null) ipclassic$scan = new GtStructures((MTEMultiBlockBase) (Object) this);
        return ipclassic$scan;
    }

    // Manual checks and addon callbacks can run before the normal pre-tick validation.
    @Inject(method = { "checkStructure", "checkMachine_TT" }, at = @At("HEAD"))
    private void ipclassic$validatePreviousScan(CallbackInfoReturnable<Boolean> callback) {
        if (ipclassic$scan != null) ipclassic$scan.beforeCheck();
    }

    @Inject(method = { "checkStructure", "checkMachine_TT" }, at = @At("RETURN"))
    private void ipclassic$releaseLocalBuild(CallbackInfoReturnable<Boolean> callback) {
        if (ipclassic$scan != null) ipclassic$scan.checkedLocal(callback.getReturnValueZ());
    }

    @Inject(method = "clearHatches", at = @At("HEAD"))
    private void ipclassic$clearPlan(CallbackInfo callback) {
        if (ipclassic$scan != null) ipclassic$scan.clear();
    }

    @Inject(method = { "onUnload", "onRemoval" }, at = @At("HEAD"))
    private void ipclassic$releasePlan(CallbackInfo callback) {
        var structure = ipclassic$scan;
        ipclassic$scan = null;
        if (structure != null) structure.unload();
    }

    // An addon may change the world or portal from a later check in the same scan.
    @WrapOperation(
        method = { "checkStructure", "checkMachine_TT" },
        at = @At(
            value = "INVOKE",
            target = "Lgregtech/api/metatileentity/implementations/MTEMultiBlockBase;checkMachine(Lgregtech/api/interfaces/tileentity/IGregTechTileEntity;Lnet/minecraft/item/ItemStack;Ljava/util/List;)V"))
    private void ipclassic$finishCheck(MTEMultiBlockBase machine, IGregTechTileEntity base, ItemStack stack,
        List<StructureError> errors, Operation<Void> original) {
        var structure = ipclassic$ensureStructure();
        // Some controllers override clearHatches without delegating to their parent.
        structure.clear();
        try (var scan = GtOffsetScan.begin(machine, base, structure)) {
            original.call(machine, base, stack, errors);
            if (!scan.finish() && errors.isEmpty()) errors.add(StructureErrorRegistry.UNKNOWN_STRUCTURE_ERROR);
        }
    }
}
