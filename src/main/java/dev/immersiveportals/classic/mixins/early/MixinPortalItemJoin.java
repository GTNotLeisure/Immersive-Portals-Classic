package dev.immersiveportals.classic.mixins.early;

import net.minecraft.entity.Entity;
import net.minecraft.world.World;
import net.minecraftforge.common.ForgeInternalHandler;
import net.minecraftforge.event.entity.EntityJoinWorldEvent;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;

import dev.immersiveportals.classic.travel.PortalItemJoin;

@Mixin(value = ForgeInternalHandler.class, remap = false)
public abstract class MixinPortalItemJoin {

    @WrapOperation(
        method = "onEntityJoinWorld",
        at = @At(
            value = "INVOKE",
            remap = true,
            target = "Lnet/minecraft/world/World;spawnEntityInWorld(Lnet/minecraft/entity/Entity;)Z"))
    private boolean ipclassic$joinReplacement(World world, Entity generated, Operation<Boolean> original,
        @Local(argsOnly = true) EntityJoinWorldEvent event) {
        return PortalItemJoin.replace(event.entity, generated, () -> original.call(world, generated));
    }
}
