package dev.immersiveportals.classic.mixins.late;

import net.minecraft.block.Block;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.ChunkCoordinates;
import net.minecraftforge.common.util.ForgeDirection;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import dev.immersiveportals.classic.compat.GtOffsetScan;
import gregtech.api.metatileentity.BaseTileEntity;

@Mixin(value = BaseTileEntity.class, remap = false)
public abstract class MixinPortalGTOffsets {

    // Absolute queries also cover GT's offset and side/distance helpers, including typed inventory and tank reads.
    @Inject(method = "getBlock(III)Lnet/minecraft/block/Block;", at = @At("HEAD"), cancellable = true)
    private void ipclassic$offsetBlock(int x, int y, int z, CallbackInfoReturnable<Block> result) {
        var read = GtOffsetScan.read(this, x, y, z, true);
        if (read != null) result.setReturnValue(read.block());
    }

    @Inject(
        method = "getBlock(Lnet/minecraft/util/ChunkCoordinates;)Lnet/minecraft/block/Block;",
        at = @At("HEAD"),
        cancellable = true)
    private void ipclassic$coordinateBlock(ChunkCoordinates pos, CallbackInfoReturnable<Block> result) {
        if (pos == null) return;
        var read = GtOffsetScan.read(this, pos.posX, pos.posY, pos.posZ, true);
        if (read != null) result.setReturnValue(read.block());
    }

    @Inject(method = "getMetaID(III)I", at = @At("HEAD"), cancellable = true)
    private void ipclassic$offsetMetadata(int x, int y, int z, CallbackInfoReturnable<Integer> result) {
        var read = GtOffsetScan.read(this, x, y, z, false);
        if (read != null) result.setReturnValue(read.metadata());
    }

    @Inject(method = "getTileEntity(III)Lnet/minecraft/tileentity/TileEntity;", at = @At("HEAD"), cancellable = true)
    private void ipclassic$offsetTile(int x, int y, int z, CallbackInfoReturnable<TileEntity> result) {
        var read = GtOffsetScan.read(this, x, y, z, false);
        if (read != null) result.setReturnValue(read.tile());
    }

    // The nearest neighbor uses a cache. Never put a remote tile into the local controller's neighbor buffer.
    @Inject(method = "getTileEntityAtSide", at = @At("HEAD"), cancellable = true)
    private void ipclassic$neighbor(ForgeDirection side, CallbackInfoReturnable<TileEntity> result) {
        if (side == null || side == ForgeDirection.UNKNOWN) return;
        var host = (BaseTileEntity) (Object) this;
        var read = GtOffsetScan
            .read(this, host.xCoord + side.offsetX, host.yCoord + side.offsetY, host.zCoord + side.offsetZ, false);
        if (read != null) result.setReturnValue(read.tile());
    }

    @Inject(method = "getAir(III)Z", at = @At("HEAD"), cancellable = true)
    private void ipclassic$offsetAir(int x, int y, int z, CallbackInfoReturnable<Boolean> result) {
        var read = GtOffsetScan.read(this, x, y, z, false);
        if (read != null) result.setReturnValue(read.air());
    }

    @Inject(method = "getLightLevel(III)B", at = @At("HEAD"), cancellable = true)
    private void ipclassic$offsetLight(int x, int y, int z, CallbackInfoReturnable<Byte> result) {
        var read = GtOffsetScan.read(this, x, y, z, false);
        if (read != null) result.setReturnValue(read.light());
    }

    @Inject(method = "getSky(III)Z", at = @At("HEAD"), cancellable = true)
    private void ipclassic$offsetSky(int x, int y, int z, CallbackInfoReturnable<Boolean> result) {
        var read = GtOffsetScan.read(this, x, y, z, false);
        if (read != null) result.setReturnValue(read.sky());
    }

    @Inject(method = "getOpacity(III)Z", at = @At("HEAD"), cancellable = true)
    private void ipclassic$offsetOpacity(int x, int y, int z, CallbackInfoReturnable<Boolean> result) {
        var read = GtOffsetScan.read(this, x, y, z, false);
        if (read != null) result.setReturnValue(
            read.block()
                .isOpaqueCube());
    }
}
