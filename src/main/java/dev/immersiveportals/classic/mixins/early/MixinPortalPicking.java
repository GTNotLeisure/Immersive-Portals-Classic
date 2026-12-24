package dev.immersiveportals.classic.mixins.early;

import net.minecraft.client.renderer.EntityRenderer;
import net.minecraft.client.renderer.RenderGlobal;
import net.minecraft.entity.Entity;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.item.ItemStack;
import net.minecraft.util.AxisAlignedBB;
import net.minecraft.util.MovingObjectPosition;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;

import dev.immersiveportals.classic.client.ActorMotion;
import dev.immersiveportals.classic.client.PortalTargeting;

@Mixin(EntityRenderer.class)
public abstract class MixinPortalPicking {

    @WrapOperation(
        method = "getMouseOver",
        at = @At(
            value = "FIELD",
            target = "Lnet/minecraft/entity/Entity;boundingBox:Lnet/minecraft/util/AxisAlignedBB;"),
        require = 0)
    private AxisAlignedBB ipclassic$visibleBounds(Entity entity, Operation<AxisAlignedBB> original, float partial) {
        return ActorMotion.bounds(entity, original.call(entity), partial);
    }

    @WrapOperation(
        method = "getMouseOver",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/entity/Entity;canBeCollidedWith()Z"),
        require = 0)
    private boolean ipclassic$activeActor(Entity entity, Operation<Boolean> original) {
        return !ActorMotion.retired(entity) && original.call(entity);
    }

    @Inject(method = "getMouseOver", at = @At("RETURN"))
    private void ipclassic$pick(float partialTicks, CallbackInfo callback) {
        PortalTargeting.pick(partialTicks);
    }

    @WrapOperation(
        method = "renderWorld",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraftforge/client/ForgeHooksClient;onDrawBlockHighlight(Lnet/minecraft/client/renderer/RenderGlobal;Lnet/minecraft/entity/player/EntityPlayer;Lnet/minecraft/util/MovingObjectPosition;ILnet/minecraft/item/ItemStack;F)Z",
            remap = false),
        require = 0)
    private boolean ipclassic$entranceHighlight(RenderGlobal renderer, EntityPlayer player, MovingObjectPosition hit,
        int subId, ItemStack stack, float partialTicks, Operation<Boolean> original) {
        /*
         * The entrance MISS has no local block. Only the destination pass may fire its highlight.
         */
        return PortalTargeting.intercepts() || original.call(renderer, player, hit, subId, stack, partialTicks);
    }
}
