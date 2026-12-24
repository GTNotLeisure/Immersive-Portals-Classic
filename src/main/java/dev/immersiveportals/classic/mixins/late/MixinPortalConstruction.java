package dev.immersiveportals.classic.mixins.late;

import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.item.ItemStack;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import com.gtnewhorizon.structurelib.alignment.constructable.ConstructableUtility;
import com.gtnewhorizon.structurelib.alignment.constructable.IConstructable;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;

import dev.immersiveportals.classic.compat.GtStructures;

@Mixin(value = ConstructableUtility.class, remap = false)
public abstract class MixinPortalConstruction {

    @WrapOperation(
        method = "handle0",
        at = @At(
            value = "INVOKE",
            ordinal = 0,
            target = "Lcom/gtnewhorizon/structurelib/alignment/constructable/IConstructable;construct(Lnet/minecraft/item/ItemStack;Z)V"))
    private static void ipclassic$construct(IConstructable machine, ItemStack trigger, boolean hints,
        Operation<Void> original, @Local(argsOnly = true) EntityPlayer actor) {
        var structure = GtStructures.Controller.of(machine);
        if (structure == null || !structure.protectsBuild() || hints || !(actor instanceof EntityPlayerMP player)) {
            original.call(machine, trigger, hints);
            return;
        }
        structure.construct(player, trigger, () -> original.call(machine, trigger, hints));
    }
}
