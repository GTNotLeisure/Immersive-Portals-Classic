package dev.immersiveportals.classic.mixins.early;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(targets = "net.minecraft.client.gui.inventory.GuiContainerCreative$ContainerCreative")
public interface AccessorPortalCreativeItems {

    @Invoker("scrollTo")
    void ipclassic$scroll(float position);
}
