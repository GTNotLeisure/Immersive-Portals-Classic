package dev.immersiveportals.classic.mixins.early;

import net.minecraft.entity.Entity;
import net.minecraft.entity.ai.EntityAITradePlayer;
import net.minecraft.entity.passive.EntityVillager;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;

import dev.immersiveportals.classic.server.PortalContainerSession;

@Mixin(EntityAITradePlayer.class)
public abstract class MixinPortalTrade {

    @WrapOperation(
        method = "shouldExecute",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/entity/passive/EntityVillager;getDistanceSqToEntity(Lnet/minecraft/entity/Entity;)D"))
    private double ipclassic$tradeDistance(EntityVillager villager, Entity customer, Operation<Double> original) {
        double distance = PortalContainerSession.tradeDistance(villager, customer);
        return distance < 0 ? original.call(villager, customer) : distance;
    }
}
