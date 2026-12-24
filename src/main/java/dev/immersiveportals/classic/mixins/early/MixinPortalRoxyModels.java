package dev.immersiveportals.classic.mixins.early;

import net.minecraft.block.Block;
import net.minecraft.world.IBlockAccess;
import net.minecraft.world.biome.BiomeGenBase;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;

import dev.immersiveportals.classic.compat.roxy.RoxyModelCache;

@Pseudo
@Mixin(targets = "net.rasanovum.roxy.legacy.bridge.LegacyModelInputs", remap = false)
public abstract class MixinPortalRoxyModels {

    @ModifyExpressionValue(
        method = "captureModel(Lnet/minecraft/block/Block;ILnet/minecraft/world/IBlockAccess;III)Lnet/rasanovum/roxy/legacy/bridge/ModelSnapshot;",
        at = @At(
            value = "INVOKE",
            remap = true,
            target = "Lnet/minecraft/world/biome/BiomeGenBase;getBiomeGenArray()[Lnet/minecraft/world/biome/BiomeGenBase;"),
        require = 0)
    private static BiomeGenBase[] ipclassic$tintBiomes(BiomeGenBase[] entries) {
        return RoxyModelCache.tintBiomes(entries);
    }

    @Inject(
        method = "captureModel(Lnet/minecraft/block/Block;ILnet/minecraft/world/IBlockAccess;III)Lnet/rasanovum/roxy/legacy/bridge/ModelSnapshot;",
        at = @At("HEAD"),
        cancellable = true,
        require = 0)
    private static void ipclassic$restoreModel(Block block, int metadata, IBlockAccess world, int x, int y, int z,
        CallbackInfoReturnable<Object> result) {
        if (world != null || x != 0 || y != 64 || z != 0) return;
        var model = RoxyModelCache.restore(block, metadata);
        if (model != null) result.setReturnValue(model);
    }

    @Inject(
        method = "captureModel(Lnet/minecraft/block/Block;ILnet/minecraft/world/IBlockAccess;III)Lnet/rasanovum/roxy/legacy/bridge/ModelSnapshot;",
        at = @At("RETURN"),
        require = 0)
    private static void ipclassic$rememberModel(Block block, int metadata, IBlockAccess world, int x, int y, int z,
        CallbackInfoReturnable<Object> result) {
        if (world == null && x == 0 && y == 64 && z == 0)
            RoxyModelCache.remember(block, metadata, result.getReturnValue());
    }
}
