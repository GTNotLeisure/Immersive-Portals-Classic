package dev.immersiveportals.classic.mixins.early;

import net.minecraft.entity.item.EntityMinecartTNT;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(EntityMinecartTNT.class)
public interface AccessorPortalTntCart {

    @Accessor("minecartTNTFuse")
    public int ipclassic$getFuse();
}
