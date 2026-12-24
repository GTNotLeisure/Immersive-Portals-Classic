package dev.immersiveportals.classic.mixins.early;

import net.minecraft.entity.item.EntityMinecartContainer;
import net.minecraft.util.DamageSource;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import dev.immersiveportals.classic.travel.PortalCargo;

@Mixin(EntityMinecartContainer.class)
public abstract class MixinPortalCartCargo implements PortalCargo.Carrier {

    @Shadow
    private boolean dropContentsWhenDead;

    @Override
    public boolean ipclassic$setCargoDrops(boolean enabled) {
        boolean previous = dropContentsWhenDead;
        dropContentsWhenDead = enabled;
        return previous;
    }

    @Inject(method = "killMinecart", at = @At("HEAD"), cancellable = true)
    private void ipclassic$discardUnownedCargo(DamageSource source, CallbackInfo callback) {
        var cart = (EntityMinecartContainer) (Object) this;
        if (!PortalCargo.reserved(cart)) return;
        /**
         * Vanilla has a second inventory drop loop in killMinecart that ignores dropContentsWhenDead.
         */
        cart.setDead();
        callback.cancel();
    }
}
