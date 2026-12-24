package dev.immersiveportals.classic.mixins.early;

import net.minecraft.entity.Entity;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.entity.item.EntityXPOrb;
import net.minecraft.entity.player.EntityPlayer;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;

import cpw.mods.fml.common.eventhandler.Event;
import cpw.mods.fml.common.eventhandler.EventBus;
import dev.immersiveportals.classic.travel.PortalPickup;

@Mixin({ EntityItem.class, EntityXPOrb.class })
public abstract class MixinPortalPickupEvent {

    @WrapOperation(
        method = "onCollideWithPlayer",
        at = @At(
            value = "INVOKE",
            remap = false,
            target = "Lcpw/mods/fml/common/eventhandler/EventBus;post(Lcpw/mods/fml/common/eventhandler/Event;)Z"),
        require = 1)
    private boolean ipclassic$authorizeAfterPickupEvent(EventBus bus, Event event, Operation<Boolean> original,
        @Local(argsOnly = true) EntityPlayer player) {
        return original.call(bus, event) || PortalPickup.veto((Entity) (Object) this, player, event);
    }
}
