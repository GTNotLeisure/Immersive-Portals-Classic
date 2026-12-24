package dev.immersiveportals.classic.mixins.late;

import java.util.TreeMap;

import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;

import dev.immersiveportals.classic.compat.PortalMapTiles;
import journeymap.client.render.map.GridRenderer;
import journeymap.client.render.map.Tile;
import journeymap.client.render.map.TilePos;

@Mixin(value = GridRenderer.class, remap = false)
public abstract class MixinPortalMapGrid {

    @Shadow
    @Final
    private TreeMap<TilePos, Tile> grid;

    @Shadow
    private int gridSizeHeight;

    @Shadow
    private int gridSizeWidth;

    @Shadow
    private String centerTileKey;

    @Unique
    private String ipclassic$landingCenter;

    /*
     * The key is replaced on each recenter. Only a completed destination grid can provide this marker.
     */
    @Inject(
        method = "center(Ljourneymap/client/model/MapType;DDI)Z",
        at = @At(
            value = "INVOKE",
            target = "Ljourneymap/client/render/map/GridRenderer;populateGrid(Ljourneymap/client/render/map/Tile;)V",
            shift = At.Shift.AFTER),
        require = 0)
    private void ipclassic$populated(CallbackInfoReturnable<Boolean> callback) {
        ipclassic$landingCenter = PortalMapTiles.active() ? centerTileKey : null;
    }

    /*
     * The native equality check precedes odd rounding, so a request for two would discard three fresh tiles.
     */
    @WrapOperation(
        method = "updateGridSize()V",
        at = @At(value = "INVOKE", target = "Ljourneymap/client/render/map/GridRenderer;setGridSizes(II)V"),
        require = 0)
    private void ipclassic$sizeGrid(GridRenderer renderer, int height, int width, Operation<Void> original) {
        var center = ipclassic$landingCenter;
        ipclassic$landingCenter = null;
        if (center != null && center == centerTileKey
            && PortalMapTiles.active()
            && height > 0
            && width > 0
            && (height | 1) == gridSizeHeight
            && (width | 1) == gridSizeWidth
            && grid.size() == gridSizeHeight * gridSizeWidth) {
            height = gridSizeHeight;
            width = gridSizeWidth;
        }
        original.call(renderer, height, width);
    }
}
