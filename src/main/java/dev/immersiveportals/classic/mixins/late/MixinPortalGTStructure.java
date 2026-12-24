package dev.immersiveportals.classic.mixins.late;

import net.minecraft.item.ItemStack;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import com.gtnewhorizon.structurelib.alignment.enumerable.ExtendedFacing;
import com.gtnewhorizon.structurelib.structure.IStructureDefinition;
import com.gtnewhorizon.structurelib.structure.IStructureWalker;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;

import dev.immersiveportals.classic.compat.GtOffsetScan;
import dev.immersiveportals.classic.compat.GtStructureWork;
import dev.immersiveportals.classic.compat.GtStructures;
import gregtech.api.metatileentity.implementations.MTEEnhancedMultiBlockBase;

@Mixin(value = MTEEnhancedMultiBlockBase.class, remap = false)
public abstract class MixinPortalGTStructure {

    @WrapOperation(
        method = "buildPiece",
        at = @At(
            value = "INVOKE",
            target = "Lcom/gtnewhorizon/structurelib/structure/IStructureDefinition;buildOrHints(Ljava/lang/Object;Lnet/minecraft/item/ItemStack;Ljava/lang/String;Lnet/minecraft/world/World;Lcom/gtnewhorizon/structurelib/alignment/enumerable/ExtendedFacing;IIIIIIZ)Z"))
    private <T> boolean ipclassic$build(IStructureDefinition<T> definition, T machine, ItemStack trigger, String piece,
        World world, ExtendedFacing facing, int x, int y, int z, int a, int b, int c, boolean hints,
        Operation<Boolean> original) {
        var structure = GtStructures.Controller.of(machine);
        var player = structure == null ? null : structure.builder(trigger);
        if (hints || !(world instanceof WorldServer server)
            || !(machine instanceof MTEEnhancedMultiBlockBase<?>controller)
            || !GtStructures.crosses(controller, definition, piece, a, b, c, player != null))
            return original.call(definition, machine, trigger, piece, world, facing, x, y, z, a, b, c, hints);
        return GtStructureWork.build(definition, machine, trigger, piece, server, facing, x, y, z, a, b, c, player);
    }

    /*
     * Do not consume survival items in the hidden local continuation of a mapped structure.
     */
    @Inject(
        method = {
            "survivalBuildPiece(Ljava/lang/String;Lnet/minecraft/item/ItemStack;IIIILcom/gtnewhorizon/structurelib/structure/ISurvivalBuildEnvironment;Z)I",
            "survivalBuildPiece(Ljava/lang/String;Lnet/minecraft/item/ItemStack;IIIILcom/gtnewhorizon/structurelib/structure/IItemSource;Lnet/minecraft/entity/player/EntityPlayerMP;Z)I" },
        at = @At("HEAD"),
        cancellable = true)
    private void ipclassic$survival(CallbackInfoReturnable<Integer> result, @Local(argsOnly = true) String piece,
        @Local(argsOnly = true, ordinal = 0) int a, @Local(argsOnly = true, ordinal = 1) int b,
        @Local(argsOnly = true, ordinal = 2) int c) {
        var machine = (MTEEnhancedMultiBlockBase<?>) (Object) this;
        if (GtStructures.crosses(machine, null, piece, a, b, c, true)) result.setReturnValue(0);
    }

    // The second iteration computes a local bounding box. Keep that in controller space.
    @WrapOperation(
        method = { "checkPiece(Ljava/lang/String;IIILjava/util/List;)Z", "checkPiece(Ljava/lang/String;III)Z" },
        at = @At(
            value = "INVOKE",
            ordinal = 0,
            target = "Lcom/gtnewhorizon/structurelib/structure/IStructureDefinition;iterate(Ljava/lang/String;Lnet/minecraft/world/World;Lcom/gtnewhorizon/structurelib/alignment/enumerable/ExtendedFacing;IIIIIILcom/gtnewhorizon/structurelib/structure/IStructureWalker;)V"))
    private <T> void ipclassic$structure(IStructureDefinition<T> definition, String piece, World world,
        ExtendedFacing facing, int x, int y, int z, int a, int b, int c, IStructureWalker<T> check,
        Operation<Void> original) {
        if (!(world instanceof WorldServer server)) {
            original.call(definition, piece, world, facing, x, y, z, a, b, c, check);
            return;
        }
        var scan = GtOffsetScan.declare(this);
        try {
            var structure = ((GtStructures.Controller) (Object) this).ipclassic$ensureStructure();
            var visit = structure.begin(definition, piece, server, facing, x, y, z, a, b, c, check);
            boolean completed = false;
            try {
                original.call(definition, piece, world, facing, x, y, z, a, b, c, visit == null ? check : visit);
                completed = true;
            } finally {
                if (visit != null) visit.finish(completed);
            }
        } finally {
            if (scan != null) scan.resume();
        }
    }
}
