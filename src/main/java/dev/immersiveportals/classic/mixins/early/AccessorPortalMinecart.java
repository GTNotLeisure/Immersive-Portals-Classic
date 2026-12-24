package dev.immersiveportals.classic.mixins.early;

import net.minecraft.entity.item.EntityMinecart;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(EntityMinecart.class)
public interface AccessorPortalMinecart {

    @Accessor("isInReverse")
    public boolean ipclassic$getReverse();

    @Accessor("isInReverse")
    public void ipclassic$setReverse(boolean value);
}
