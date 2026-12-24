package dev.immersiveportals.classic.mixins.late;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;

import dev.immersiveportals.classic.compat.TelepadMenu;
import dev.immersiveportals.classic.server.PortalContainerSession;
import micdoodle8.mods.galacticraft.planets.asteroids.tile.TileEntityShortRangeTelepad;
import micdoodle8.mods.galacticraft.planets.asteroids.tile.TileEntityTelepadFake;

@Mixin(value = TileEntityTelepadFake.class, remap = false)
public abstract class MixinPortalTelepadPart {

    @WrapOperation(
        method = "onActivated",
        at = @At(
            value = "INVOKE",
            target = "Lmicdoodle8/mods/galacticraft/planets/asteroids/tile/TileEntityTelepadFake;getBaseTelepad()Lmicdoodle8/mods/galacticraft/planets/asteroids/tile/TileEntityShortRangeTelepad;"))
    private TileEntityShortRangeTelepad ipclassic$base(TileEntityTelepadFake part,
        Operation<TileEntityShortRangeTelepad> original) {
        var selection = PortalContainerSession.currentTarget();
        return selection != null && selection.tile() == part ? TelepadMenu.controller(part) : original.call(part);
    }
}
