package dev.immersiveportals.classic.mixins.late;

import java.util.ArrayList;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;

import dev.immersiveportals.classic.compat.PortalMapSettings;
import dev.immersiveportals.classic.compat.PortalMapTiles;
import journeymap.client.data.WorldData;
import journeymap.client.io.IconSetFileHandler.IconSetStringListProvider;

@Mixin(value = WorldData.class, remap = false)
public abstract class MixinPortalMapData {

    @WrapOperation(
        method = "load(Ljava/lang/Class;)Ljourneymap/client/data/WorldData;",
        at = @At(
            value = "INVOKE",
            target = "Ljourneymap/client/io/IconSetFileHandler;getEntityIconSetNames()Ljava/util/ArrayList;"),
        require = 0)
    private ArrayList<String> ipclassic$iconSets(Operation<ArrayList<String>> original) {
        if (!PortalMapTiles.active()) return original.call();
        return new ArrayList<>(PortalMapSettings.choices(IconSetStringListProvider.class, () -> original.call()));
    }
}
