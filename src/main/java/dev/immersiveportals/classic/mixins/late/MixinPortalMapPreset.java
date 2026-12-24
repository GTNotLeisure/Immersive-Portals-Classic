package dev.immersiveportals.classic.mixins.late;

import java.io.File;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.Slice;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;

import dev.immersiveportals.classic.compat.PortalMapTiles;
import journeymap.client.JourneymapClient;
import journeymap.client.model.MapType;
import journeymap.client.properties.MiniMapProperties;
import journeymap.client.properties.MiniMapProperties2;
import journeymap.client.render.map.GridRenderer;
import journeymap.client.ui.minimap.MiniMap;

@Mixin(value = MiniMap.class, remap = false)
public abstract class MixinPortalMapPreset {

    @Shadow
    private long initTime;

    @Shadow
    private MiniMapProperties miniMapProperties;

    @Unique
    private Class<?> ipclassic$displayedPreset;

    @Unique
    private boolean ipclassic$landingRefresh;

    /*
     * A native reload can replace the settings object. Keep the displayed preset without reactivating either file.
     */
    @Inject(method = "reset()V", at = @At("HEAD"))
    private void ipclassic$bindPreset(CallbackInfo callback) {
        if (!PortalMapTiles.active() || miniMapProperties == null) return;
        var type = miniMapProperties.getClass();
        MiniMapProperties current;
        if (type == MiniMapProperties.class) current = JourneymapClient.getMiniMapProperties1();
        else if (type == MiniMapProperties2.class) current = JourneymapClient.getMiniMapProperties2();
        else return;
        if (current != null && current.getClass() == type) miniMapProperties = current;
    }

    /*
     * Grid initialization advances the refresh timestamp before the destination radar and waypoint steps exist.
     */
    @Inject(method = "reset()V", at = @At("RETURN"), require = 0)
    private void ipclassic$refreshMarkers(CallbackInfo callback) {
        ipclassic$landingRefresh = PortalMapTiles.active();
        var type = miniMapProperties == null ? null : miniMapProperties.getClass();
        ipclassic$displayedPreset = type == MiniMapProperties.class || type == MiniMapProperties2.class ? type : null;
    }

    /*
     * Only the last read guards generateDrawSteps. Leave world refresh and grid updates on their native schedule.
     */
    @ModifyVariable(
        method = "drawMap(ZF)V",
        slice = @Slice(
            from = @At(
                value = "INVOKE",
                target = "Ljourneymap/client/render/map/GridRenderer;updateTiles(Ljourneymap/client/model/MapType;IZIIZDD)V"),
            to = @At(
                value = "INVOKE",
                target = "Ljourneymap/client/JourneymapClient;getWaypointProperties()Ljourneymap/client/properties/WaypointProperties;")),
        at = @At("LOAD"),
        name = "doStateRefresh",
        require = 0)
    private boolean ipclassic$refreshOnArrival(boolean refresh) {
        return refresh || ipclassic$landingRefresh;
    }

    @Inject(
        method = "drawMap(ZF)V",
        at = @At(
            value = "INVOKE",
            target = "Ljourneymap/client/model/MapState;updateLastRefresh()V",
            shift = At.Shift.AFTER),
        require = 0)
    private void ipclassic$markersReady(boolean preview, float partialTicks, CallbackInfo callback) {
        ipclassic$landingRefresh = false;
    }

    /*
     * A monitor restart keeps the existing preset and label timeout.
     */
    @ModifyExpressionValue(
        method = "reset",
        at = @At(value = "INVOKE", target = "Ljava/lang/System;currentTimeMillis()J"))
    private long ipclassic$presetTime(long now) {
        return PortalMapTiles.active() && miniMapProperties != null
            && ipclassic$displayedPreset == miniMapProperties.getClass() ? initTime : now;
    }

    /*
     * A forced updateDisplayVars call already initializes the grid.
     */
    @WrapWithCondition(
        method = "reset()V",
        at = @At(value = "INVOKE", target = "Ljourneymap/client/ui/minimap/MiniMap;initGridRenderer()V"))
    private boolean ipclassic$initializeOnce(MiniMap minimap) {
        return !PortalMapTiles.active();
    }

    @WrapOperation(
        method = "initGridRenderer()V",
        at = @At(
            value = "INVOKE",
            target = "Ljourneymap/client/render/map/GridRenderer;setContext(Ljava/io/File;Ljourneymap/client/model/MapType;)V"))
    private void ipclassic$replaceGrid(GridRenderer grid, File directory, MapType type, Operation<Void> original) {
        /*
         * The center key omits the dimension. Matching coordinates can otherwise keep the old grid.
         */
        if (PortalMapTiles.active()) grid.clear();
        original.call(grid, directory, type);
    }
}
