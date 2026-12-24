package dev.immersiveportals.classic.mixins.early;

import net.minecraft.client.entity.EntityPlayerSP;
import net.minecraft.entity.Entity;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;

import dev.immersiveportals.classic.travel.PortalCollision;

@Mixin(EntityPlayerSP.class)
public abstract class MixinPortalWallPush {

    /**
     * Player API moves pushOutOfBlocks into a delegate but retains the original cube sample.
     */
    @ModifyReturnValue(method = "isBlockTranslucent", at = @At("RETURN"), require = 0)
    private boolean ipclassic$backing(boolean occupied, int x, int y, int z) {
        return occupied && !PortalCollision.backingCube((Entity) (Object) this, x, y, z);
    }
}
