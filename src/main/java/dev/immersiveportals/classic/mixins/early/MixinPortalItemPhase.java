package dev.immersiveportals.classic.mixins.early;

import net.minecraft.client.renderer.entity.RenderItem;
import net.minecraft.entity.item.EntityItem;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.Slice;

import com.llamalad7.mixinextras.sugar.Local;

import dev.immersiveportals.classic.travel.ItemPhase;

@Mixin(RenderItem.class)
public abstract class MixinPortalItemPhase {

    @ModifyArg(
        method = "doRender(Lnet/minecraft/entity/item/EntityItem;DDDFF)V",
        slice = @Slice(
            from = @At(
                value = "INVOKE",
                target = "Lnet/minecraft/client/renderer/entity/RenderItem;shouldBob()Z",
                remap = false)),
        at = @At(value = "INVOKE", target = "Lnet/minecraft/util/MathHelper;sin(F)F", ordinal = 0),
        index = 0,
        require = 0)
    private float ipclassic$bobAngle(float radians, @Local(argsOnly = true) EntityItem item) {
        return ItemPhase.bobAngle(item, radians);
    }
}
