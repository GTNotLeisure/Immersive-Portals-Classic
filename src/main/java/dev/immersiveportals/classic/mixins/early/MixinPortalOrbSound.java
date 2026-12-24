package dev.immersiveportals.classic.mixins.early;

import net.minecraft.entity.Entity;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.entity.item.EntityXPOrb;
import net.minecraft.world.World;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;

import dev.immersiveportals.classic.travel.PortalPickup;

@Mixin({ EntityItem.class, EntityXPOrb.class })
public abstract class MixinPortalOrbSound {

    @WrapOperation(
        method = "onCollideWithPlayer",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/world/World;playSoundAtEntity(Lnet/minecraft/entity/Entity;Ljava/lang/String;FF)V"))
    private void ipclassic$collectorWorld(World world, Entity player, String sound, float volume, float pitch,
        Operation<Void> original) {
        if (PortalPickup.collecting((Entity) (Object) this, player)) world = player.worldObj;
        original.call(world, player, sound, volume, pitch);
    }
}
