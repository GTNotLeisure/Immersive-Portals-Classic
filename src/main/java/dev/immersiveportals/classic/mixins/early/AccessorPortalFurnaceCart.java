package dev.immersiveportals.classic.mixins.early;

import net.minecraft.entity.item.EntityMinecartFurnace;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(EntityMinecartFurnace.class)
public interface AccessorPortalFurnaceCart {

    @Accessor("fuel")
    public int ipclassic$getFuel();

    @Accessor("fuel")
    public void ipclassic$setFuel(int value);

    @Invoker("isMinecartPowered")
    public boolean ipclassic$isPowered();

    @Invoker("setMinecartPowered")
    public void ipclassic$setPowered(boolean powered);
}
