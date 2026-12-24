package dev.immersiveportals.classic.mixins.late;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;

import dev.immersiveportals.classic.travel.PortalCargo;
import ganymedes01.etfuturum.entities.EntityNewBoatWithChest;

@Mixin(value = EntityNewBoatWithChest.class, remap = false)
public abstract class MixinPortalBoatCargo implements PortalCargo.Carrier {

    @Shadow
    private boolean dropContentsWhenDead;

    @Override
    public boolean ipclassic$setCargoDrops(boolean enabled) {
        boolean previous = dropContentsWhenDead;
        dropContentsWhenDead = enabled;
        return previous;
    }
}
