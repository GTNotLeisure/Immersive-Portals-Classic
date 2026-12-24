package dev.immersiveportals.classic.mixins.late;

import java.lang.ref.WeakReference;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

import micdoodle8.mods.galacticraft.api.vector.BlockVec3;
import micdoodle8.mods.galacticraft.planets.asteroids.tile.TileEntityMinerBase;

@Mixin(value = TileEntityMinerBase.class, remap = false)
public interface AccessorPortalAstroDock {

    @Accessor("mainBlockPosition")
    BlockVec3 ipclassic$controllerPosition();

    @Accessor("masterTile")
    WeakReference<TileEntityMinerBase> ipclassic$controllerReference();
}
