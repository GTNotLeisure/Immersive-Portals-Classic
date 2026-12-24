package dev.immersiveportals.classic.mixins.late;

import net.minecraft.block.Block;
import net.minecraft.entity.Entity;
import net.minecraft.entity.effect.EntityLightningBolt;
import net.minecraft.world.World;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Share;
import com.llamalad7.mixinextras.sugar.ref.LocalRef;

import dev.immersiveportals.classic.compat.GtLightningRod;
import gregtech.api.interfaces.tileentity.IGregTechTileEntity;
import gregtech.common.tileentities.generators.MTELightningRod;

@Mixin(value = MTELightningRod.class, remap = false)
public abstract class MixinPortalGTLightningRod {

    @Inject(
        method = "onPostTick",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/world/World;isThundering()Z", ordinal = 0, remap = true),
        require = 1)
    private void ipclassic$column(IGregTechTileEntity base, long tick, CallbackInfo callback,
        @Share("ipclassic$rod") LocalRef<GtLightningRod> active) {
        active.set(GtLightningRod.trace(base.getWorld(), base.getXCoord(), base.getYCoord(), base.getZCoord()));
    }

    @ModifyExpressionValue(
        method = "onPostTick",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/world/World;isThundering()Z", remap = true),
        require = 3)
    private boolean ipclassic$thunder(boolean original, @Share("ipclassic$rod") LocalRef<GtLightningRod> active) {
        var rod = active.get();
        return rod == null ? original
            : rod.path()
                .thundering();
    }

    @ModifyExpressionValue(
        method = "onPostTick",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/world/World;isRaining()Z", remap = true),
        require = 1)
    private boolean ipclassic$rain(boolean original, @Share("ipclassic$rod") LocalRef<GtLightningRod> active) {
        var rod = active.get();
        return rod == null ? original
            : rod.path()
                .raining();
    }

    /*
     * Only the scan reaches the translated ceiling. GT keeps its native probability denominator.
     */
    @ModifyExpressionValue(
        method = "onPostTick",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/world/World;getHeight()I", ordinal = 0, remap = true),
        require = 1)
    private int ipclassic$ceiling(int original, @Share("ipclassic$rod") LocalRef<GtLightningRod> active) {
        var rod = active.get();
        return rod == null ? original : rod.height();
    }

    @WrapOperation(
        method = "onPostTick",
        at = @At(
            value = "INVOKE",
            target = "Lgregtech/api/interfaces/tileentity/IGregTechTileEntity;getBlock(III)Lnet/minecraft/block/Block;"),
        require = 1)
    private Block ipclassic$block(IGregTechTileEntity base, int x, int y, int z, Operation<Block> original,
        @Share("ipclassic$rod") LocalRef<GtLightningRod> active) {
        var rod = active.get();
        return rod == null ? original.call(base, x, y, z) : rod.read(y);
    }

    @Inject(
        method = "onPostTick",
        at = @At(
            value = "INVOKE",
            target = "Lgregtech/api/interfaces/tileentity/IGregTechTileEntity;increaseStoredEnergyUnits(JZ)Z"),
        cancellable = true,
        require = 1)
    private void ipclassic$charge(CallbackInfo callback, @Share("ipclassic$rod") LocalRef<GtLightningRod> active) {
        var rod = active.get();
        if (rod != null && !rod.ready()) callback.cancel();
    }

    @WrapOperation(
        method = "onPostTick",
        at = @At(
            value = "NEW",
            target = "(Lnet/minecraft/world/World;DDD)Lnet/minecraft/entity/effect/EntityLightningBolt;",
            remap = true),
        require = 1)
    private EntityLightningBolt ipclassic$bolt(World world, double x, double y, double z,
        Operation<EntityLightningBolt> original, @Share("ipclassic$rod") LocalRef<GtLightningRod> active) {
        var rod = active.get();
        if (rod == null) return original.call(world, x, y, z);
        var tip = rod.strike((int) y);
        return tip == null ? null : original.call(tip.world(), (double) tip.x(), (double) tip.y(), (double) tip.z());
    }

    @WrapOperation(
        method = "onPostTick",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/world/World;addWeatherEffect(Lnet/minecraft/entity/Entity;)Z",
            remap = true),
        require = 1)
    private boolean ipclassic$strike(World world, Entity bolt, Operation<Boolean> original,
        @Share("ipclassic$rod") LocalRef<GtLightningRod> active) {
        var rod = active.get();
        if (rod == null) return original.call(world, bolt);
        if (bolt == null || !original.call(bolt.worldObj, bolt)) return false;
        rod.markStruck();
        return true;
    }

    @WrapOperation(
        method = "onPostTick",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/world/World;setBlockToAir(III)Z", remap = true),
        require = 1)
    private boolean ipclassic$breakFence(World world, int x, int y, int z, Operation<Boolean> original,
        @Share("ipclassic$rod") LocalRef<GtLightningRod> active) {
        var rod = active.get();
        if (rod == null) return original.call(world, x, y, z);
        var cell = rod.removal(y);
        return cell != null && original.call(cell.world(), cell.x(), cell.y(), cell.z());
    }
}
