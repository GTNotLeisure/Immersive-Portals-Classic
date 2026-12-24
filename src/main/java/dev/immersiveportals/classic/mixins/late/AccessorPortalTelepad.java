package dev.immersiveportals.classic.mixins.late;

import java.lang.ref.WeakReference;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

import micdoodle8.mods.galacticraft.planets.asteroids.tile.TileEntityShortRangeTelepad;
import micdoodle8.mods.galacticraft.planets.asteroids.tile.TileEntityTelepadFake;

@Mixin(value = TileEntityTelepadFake.class, remap = false)
public interface AccessorPortalTelepad {

    @Accessor("mainTelepad")
    WeakReference<TileEntityShortRangeTelepad> ipclassic$telepad();
}
