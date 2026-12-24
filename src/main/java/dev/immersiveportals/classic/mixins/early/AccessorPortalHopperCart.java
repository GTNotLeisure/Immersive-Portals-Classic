package dev.immersiveportals.classic.mixins.early;

import net.minecraft.entity.item.EntityMinecartHopper;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(EntityMinecartHopper.class)
public interface AccessorPortalHopperCart {

    @Accessor("transferTicker")
    public int ipclassic$getTransferTicker();
}
