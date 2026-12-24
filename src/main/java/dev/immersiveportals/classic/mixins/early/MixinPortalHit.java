package dev.immersiveportals.classic.mixins.early;

import net.minecraft.util.MovingObjectPosition;

import org.spongepowered.asm.mixin.Mixin;

import dev.immersiveportals.classic.portal.PortalRay;

@Mixin(MovingObjectPosition.class)
public abstract class MixinPortalHit implements PortalRay.Snapshot {

    @Override
    public MovingObjectPosition ipclassic$copyHit() {
        try {
            return (MovingObjectPosition) super.clone();
        } catch (CloneNotSupportedException impossible) {
            throw new AssertionError(impossible);
        }
    }
}
