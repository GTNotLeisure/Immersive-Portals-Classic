package dev.immersiveportals.classic.mixins.late;

import net.minecraft.block.Block;
import net.minecraft.world.World;
import net.minecraftforge.fluids.FluidStack;

import org.objectweb.asm.Opcodes;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;

import dev.immersiveportals.classic.compat.GtWater;
import gregtech.api.interfaces.tileentity.IGregTechTileEntity;
import gtPlusPlus.xmod.gregtech.common.tileentities.machines.multi.processing.MTEIndustrialWashPlantLegacy;
import gtPlusPlus.xmod.gregtech.common.tileentities.machines.multi.production.MTEIndustrialFishingPondLegacy;
import gtPlusPlus.xmod.gregtech.common.tileentities.machines.multi.production.algae.MTEAlgaePondBaseLegacy;

@Mixin(
    value = { MTEIndustrialWashPlantLegacy.class, MTEIndustrialFishingPondLegacy.class, MTEAlgaePondBaseLegacy.class },
    remap = false)
public abstract class MixinPortalGTPools {

    @WrapMethod(method = "checkForWater()Z")
    private boolean ipclassic$pool(Operation<Boolean> original) {
        return GtWater.check(this, () -> original.call());
    }

    @WrapOperation(
        method = "checkForWater",
        at = @At(
            value = "INVOKE",
            target = "Lgregtech/api/interfaces/tileentity/IGregTechTileEntity;getBlockOffset(III)Lnet/minecraft/block/Block;"),
        require = 1)
    private Block ipclassic$read(IGregTechTileEntity base, int x, int y, int z, Operation<Block> original) {
        var pool = GtWater.current(this);
        return pool == null ? original.call(base, x, y, z) : pool.read(base, x, y, z);
    }

    @WrapOperation(
        method = "checkForWater",
        at = @At(value = "FIELD", target = "Lnet/minecraftforge/fluids/FluidStack;amount:I", opcode = Opcodes.PUTFIELD),
        require = 1)
    private void ipclassic$water(FluidStack source, int amount, Operation<Void> original) {
        var pool = GtWater.current(this);
        if (pool == null) original.call(source, amount);
        else pool.reserve(source, amount, () -> original.call(source, amount));
    }

    @WrapOperation(
        method = "checkForWater",
        at = @At(
            value = "INVOKE",
            remap = true,
            target = "Lnet/minecraft/world/World;setBlock(IIILnet/minecraft/block/Block;)Z"),
        require = 1)
    private boolean ipclassic$fill(World world, int x, int y, int z, Block block, Operation<Boolean> original) {
        var pool = GtWater.current(this);
        return pool == null ? original.call(world, x, y, z, block)
            : pool
                .place(world, x, y, z, block, cell -> original.call(cell.world(), cell.x(), cell.y(), cell.z(), block));
    }
}
