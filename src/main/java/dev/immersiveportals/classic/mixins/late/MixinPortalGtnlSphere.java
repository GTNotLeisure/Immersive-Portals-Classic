package dev.immersiveportals.classic.mixins.late;

import org.objectweb.asm.Opcodes;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;
import com.llamalad7.mixinextras.sugar.Share;
import com.llamalad7.mixinextras.sugar.ref.LocalBooleanRef;
import com.science.gtnl.common.machine.multiblock.AtomicEnergyExcitationPlant;

@Mixin(value = AtomicEnergyExcitationPlant.class, remap = false)
public abstract class MixinPortalGtnlSphere {

    /*
     * GTNL uses this saved flag to decide whether to restore the physical sphere.
     */
    @ModifyExpressionValue(
        method = { "destroySphere", "buildSphere" },
        at = @At(
            value = "INVOKE",
            target = "Lcom/science/gtnl/common/machine/multiblock/AtomicEnergyExcitationPlant;buildPiece(Ljava/lang/String;Lnet/minecraft/item/ItemStack;ZIII)Z"))
    private boolean ipclassic$conversion(boolean built, @Share("ipclassic$converted") LocalBooleanRef converted) {
        converted.set(built);
        return built;
    }

    @WrapWithCondition(
        method = { "destroySphere", "buildSphere" },
        at = @At(
            value = "FIELD",
            opcode = Opcodes.PUTFIELD,
            target = "Lcom/science/gtnl/common/machine/multiblock/AtomicEnergyExcitationPlant;isRenderActive:Z"))
    private boolean ipclassic$updateSphere(AtomicEnergyExcitationPlant machine, boolean active,
        @Share("ipclassic$converted") LocalBooleanRef converted) {
        return converted.get();
    }
}
