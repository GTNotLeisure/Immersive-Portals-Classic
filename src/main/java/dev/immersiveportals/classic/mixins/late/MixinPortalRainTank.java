package dev.immersiveportals.classic.mixins.late;

import net.minecraft.tileentity.TileEntity;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;

import dev.immersiveportals.classic.compat.WeatherOrigins;
import forestry.factory.tiles.TileRaintank;

@Mixin(value = TileRaintank.class, remap = false)
public abstract class MixinPortalRainTank {

    /*
     * Forestry persists the local biome test. A temporary opening must never change the saved value.
     */
    @ModifyExpressionValue(
        method = "updateServerSide",
        at = @At(value = "FIELD", target = "Lforestry/factory/tiles/TileRaintank;isValidBiome:Z"),
        require = 1)
    private boolean ipclassic$climate(boolean original) {
        var tile = (TileEntity) (Object) this;
        var path = WeatherOrigins.sample(tile.getWorldObj(), tile);
        return path == null ? original : path.precipitationPossible();
    }
}
