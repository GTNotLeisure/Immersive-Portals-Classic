package dev.immersiveportals.classic.mixins.late;

import net.minecraftforge.common.util.ForgeDirection;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

import li.cil.oc.common.tileentity.Rack;
import scala.Option;

@Mixin(value = Rack.class, remap = false)
public interface AccessorPortalRack {

    @Invoker("isRelayEnabled_$eq")
    public void ipclassic$setRelay(boolean enabled);

    @Invoker("connect")
    public void ipclassic$connect(int slot, int index, Option<ForgeDirection> side);
}
