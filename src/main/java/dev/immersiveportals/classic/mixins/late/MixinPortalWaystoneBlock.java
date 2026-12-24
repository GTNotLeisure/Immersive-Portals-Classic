package dev.immersiveportals.classic.mixins.late;

import net.blay09.mods.waystones.block.BlockWaystone;
import net.blay09.mods.waystones.block.TileWaystone;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.world.World;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import dev.immersiveportals.classic.api.PortalContext;
import dev.immersiveportals.classic.compat.WaystoneMenu;

@Mixin(value = BlockWaystone.class, remap = false)
public abstract class MixinPortalWaystoneBlock {

    @Inject(method = "setSpawnPoint", at = @At("HEAD"), cancellable = true)
    private static void ipclassic$spawn(World world, EntityPlayer player, TileWaystone stone, CallbackInfo callback) {
        if (world.provider.dimensionId == player.dimension) return;
        var context = PortalContext.current(player);
        if (context == null || context.world() != world) return;
        WaystoneMenu.spawn(player, stone);
        callback.cancel();
    }
}
