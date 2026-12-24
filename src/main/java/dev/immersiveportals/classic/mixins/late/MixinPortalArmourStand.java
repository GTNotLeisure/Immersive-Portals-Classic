package dev.immersiveportals.classic.mixins.late;

import net.minecraft.entity.player.EntityPlayer;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import dev.immersiveportals.classic.net.SceneAppearance;
import dev.immersiveportals.classic.server.PortalInteraction;
import ganymedes01.etfuturum.entities.EntityArmourStand;
import ganymedes01.etfuturum.entities.Rotations;

@Mixin(value = EntityArmourStand.class, remap = false)
public abstract class MixinPortalArmourStand implements SceneAppearance.Watcher {

    @Shadow
    private Rotations getRotations(int index) {
        throw new AssertionError();
    }

    @Override
    public void ipclassic$refreshAppearance() {
        var stand = (EntityArmourStand) (Object) this;
        /**
         * The native renderer reads these six caches, normally refreshed during the entity's world tick.
         */
        stand.setHeadRotation(getRotations(12));
        stand.setBodyRotation(getRotations(15));
        stand.setLeftArmRotation(getRotations(18));
        stand.setRightArmRotation(getRotations(21));
        stand.setLeftLegRotation(getRotations(24));
        stand.setRightLegRotation(getRotations(27));
    }

    @Inject(
        method = "interact(Lnet/minecraft/entity/player/EntityPlayer;)Z",
        at = @At("HEAD"),
        cancellable = true,
        remap = true,
        require = 1)
    private void ipclassic$useAt(EntityPlayer player, CallbackInfoReturnable<Boolean> callback) {
        var stand = (EntityArmourStand) (Object) this;
        if (stand.worldObj.isRemote) return;
        var point = PortalInteraction.interactionPoint(player, stand);
        if (point != null) callback.setReturnValue(stand.interact(player, point));
    }
}
