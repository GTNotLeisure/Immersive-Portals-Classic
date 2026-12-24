package dev.immersiveportals.classic.mixins.early;

import net.minecraft.entity.item.EntityXPOrb;
import net.minecraft.entity.player.EntityPlayer;

import org.objectweb.asm.Opcodes;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import dev.immersiveportals.classic.travel.PortalPickup;

@Mixin(EntityXPOrb.class)
public abstract class MixinPortalOrb implements PortalPickup.Orb {

    @Shadow
    private EntityPlayer closestPlayer;

    @Shadow
    private int xpTargetColor;

    @Override
    public void ipclassic$resetAttraction() {
        closestPlayer = null;
        /**
         * Make the next native search due for any entity ID without advancing the render colour.
         */
        xpTargetColor = ((EntityXPOrb) (Object) this).xpColor - 21;
    }

    @Inject(method = "onUpdate", at = @At("HEAD"))
    private void ipclassic$releaseDepartedPlayer(CallbackInfo callback) {
        if (closestPlayer == null) return;
        var orb = (EntityXPOrb) (Object) this;
        if (closestPlayer.worldObj != orb.worldObj || closestPlayer.isDead) ipclassic$resetAttraction();
    }

    /**
     * The first X write is lava motion. Only the second write applies the local player's pull.
     */
    @Inject(
        method = "onUpdate",
        at = @At(
            value = "FIELD",
            target = "Lnet/minecraft/entity/item/EntityXPOrb;motionX:D",
            opcode = Opcodes.PUTFIELD,
            ordinal = 1),
        require = 0)
    private void ipclassic$recordLocalPull(CallbackInfo callback) {
        PortalPickup.attracted((EntityXPOrb) (Object) this);
    }
}
