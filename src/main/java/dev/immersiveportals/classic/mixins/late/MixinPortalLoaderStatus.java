package dev.immersiveportals.classic.mixins.late;

import net.minecraft.tileentity.TileEntity;
import net.minecraft.world.World;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;

import dev.immersiveportals.classic.client.MenuWorld;
import dev.immersiveportals.classic.client.PortalTileView;
import dev.immersiveportals.classic.compat.GalacticraftMenu;
import micdoodle8.mods.galacticraft.core.energy.tile.TileBaseElectricBlock;

@Mixin(value = TileBaseElectricBlock.class, remap = false)
public abstract class MixinPortalLoaderStatus {

    @WrapOperation(
        method = "getGUIstatus",
        at = @At(
            value = "INVOKE",
            target = "Lmicdoodle8/mods/galacticraft/core/util/RedstoneUtil;isBlockReceivingRedstone(Lnet/minecraft/world/World;III)Z"))
    private boolean ipclassic$powered(World world, int x, int y, int z, Operation<Boolean> original) {
        if (world instanceof MenuWorld
            && PortalTileView.adapter((TileEntity) (Object) this) instanceof GalacticraftMenu menu)
            return menu.powered();
        return original.call(world, x, y, z);
    }
}
