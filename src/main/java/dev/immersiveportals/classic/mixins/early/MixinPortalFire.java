package dev.immersiveportals.classic.mixins.early;

import net.minecraft.block.BlockFire;
import net.minecraft.world.World;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import dev.immersiveportals.classic.travel.NetherPortals;

@Mixin(BlockFire.class)
public abstract class MixinPortalFire {

    @Inject(method = "onBlockAdded", at = @At("HEAD"), cancellable = true)
    private void ipclassic$ignite(World world, int x, int y, int z, CallbackInfo ci) {
        if (NetherPortals.ignite(world, x, y, z)) {
            ci.cancel();
        }
    }
}
