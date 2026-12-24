package dev.immersiveportals.classic.mixins.late;

import net.minecraft.tileentity.TileEntity;
import net.minecraft.world.World;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;

import dev.immersiveportals.classic.compat.SolarMenu;
import dev.immersiveportals.classic.server.PortalContainerSession;
import micdoodle8.mods.galacticraft.core.tile.TileEntityMulti;

@Mixin(value = TileEntityMulti.class, remap = false)
public abstract class MixinPortalSolarPart {

    @WrapOperation(
        method = "onBlockActivated",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/world/World;getTileEntity(III)Lnet/minecraft/tileentity/TileEntity;",
            remap = true))
    private TileEntity ipclassic$base(World world, int x, int y, int z, Operation<TileEntity> original) {
        var selection = PortalContainerSession.currentTarget();
        var part = (TileEntityMulti) (Object) this;
        return selection != null && selection.tile() == part && selection.world() == world && SolarMenu.multiblock(part)
            ? SolarMenu.controller(part)
            : original.call(world, x, y, z);
    }
}
