package dev.immersiveportals.classic.mixins.late;

import net.minecraft.world.ChunkCoordIntPair;
import net.minecraft.world.World;

import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.Slice;

import com.llamalad7.mixinextras.sugar.Local;

import dev.immersiveportals.classic.compat.GtPollution;
import gregtech.common.pollution.Pollution;

@Mixin(value = Pollution.class, remap = false)
public abstract class MixinPortalGTPollution {

    @Shadow
    @Final
    private World world;

    /*
     * Smog, the final storage write and GT's client packet must all see the same remaining amount.
     */
    @ModifyVariable(
        method = "tickPollutionInWorld",
        slice = @Slice(
            from = @At(
                value = "INVOKE",
                target = "Lgregtech/common/pollution/Pollution;setChunkPollution(Lnet/minecraft/world/ChunkCoordIntPair;I)V",
                ordinal = 0),
            to = @At(value = "FIELD", target = "Lgregtech/common/GTProxy;mPollutionSmogLimit:I")),
        at = @At(value = "LOAD", ordinal = 0),
        index = 5,
        require = 1)
    private int ipclassic$spread(int value, @Local(index = 3) ChunkCoordIntPair origin) {
        return GtPollution.spread(world, origin, value);
    }
}
