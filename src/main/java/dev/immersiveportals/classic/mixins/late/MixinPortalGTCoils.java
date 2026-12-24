package dev.immersiveportals.classic.mixins.late;

import net.minecraft.world.World;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;

import dev.immersiveportals.classic.compat.GtStructures;
import gregtech.api.metatileentity.implementations.MTEMultiBlockBase;
import gregtech.common.data.GTCoilTracker;
import it.unimi.dsi.fastutil.longs.LongList;

@Mixin(value = GTCoilTracker.class, remap = false)
public abstract class MixinPortalGTCoils {

    @ModifyExpressionValue(
        method = "activate(Lgregtech/api/metatileentity/implementations/MTEMultiBlockBase;Lit/unimi/dsi/fastutil/longs/LongList;)Lgregtech/common/data/GTCoilTracker$MultiCoilLease;",
        at = @At(
            value = "INVOKE",
            target = "Lgregtech/api/interfaces/tileentity/IGregTechTileEntity;getWorld()Lnet/minecraft/world/World;"))
    private static World ipclassic$coilWorld(World world, MTEMultiBlockBase owner, LongList coils) {
        return owner instanceof GtStructures.CoilHost host ? host.ipclassic$coilWorld(world, coils) : world;
    }
}
