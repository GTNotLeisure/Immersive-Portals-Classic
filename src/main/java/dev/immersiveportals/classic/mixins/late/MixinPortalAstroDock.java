package dev.immersiveportals.classic.mixins.late;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;

import dev.immersiveportals.classic.compat.AstroDockMenu;
import dev.immersiveportals.classic.server.PortalContainerSession;
import micdoodle8.mods.galacticraft.planets.asteroids.tile.TileEntityMinerBase;

@Mixin(value = TileEntityMinerBase.class, remap = false)
public abstract class MixinPortalAstroDock {

    @WrapOperation(
        method = "onActivated",
        at = @At(
            value = "INVOKE",
            target = "Lmicdoodle8/mods/galacticraft/planets/asteroids/tile/TileEntityMinerBase;getMaster()Lmicdoodle8/mods/galacticraft/planets/asteroids/tile/TileEntityMinerBase;"))
    private TileEntityMinerBase ipclassic$master(TileEntityMinerBase dock, Operation<TileEntityMinerBase> original) {
        var selection = PortalContainerSession.currentTarget();
        return selection != null && selection.tile() == dock ? AstroDockMenu.controller(dock) : original.call(dock);
    }
}
