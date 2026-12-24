package dev.immersiveportals.classic.mixins.early;

import java.util.List;

import net.minecraft.entity.Entity;
import net.minecraft.util.AxisAlignedBB;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;

import dev.immersiveportals.classic.travel.PortalCollision;

@Mixin(Entity.class)
public abstract class MixinPortalWallPlacement {

    /**
     * A native tracker update raises a dropped item to the highest colliding box in its new column.
     */
    @ModifyExpressionValue(
        method = "setPositionAndRotation2",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/world/World;getCollidingBoundingBoxes(Lnet/minecraft/entity/Entity;Lnet/minecraft/util/AxisAlignedBB;)Ljava/util/List;"),
        require = 0)
    private List<AxisAlignedBB> ipclassic$placement(List<AxisAlignedBB> boxes) {
        return PortalCollision.pushBoxes((Entity) (Object) this, boxes);
    }
}
