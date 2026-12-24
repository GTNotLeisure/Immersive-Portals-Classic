package dev.immersiveportals.classic.mixins.early;

import java.util.Map;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

import cpw.mods.fml.common.ModContainer;
import cpw.mods.fml.common.network.IGuiHandler;
import cpw.mods.fml.common.network.NetworkRegistry;

@Mixin(value = NetworkRegistry.class, remap = false)
public interface AccessorPortalGuiHandlers {

    @Accessor("serverGuiHandlers")
    Map<ModContainer, IGuiHandler> ipclassic$guiHandlers();
}
