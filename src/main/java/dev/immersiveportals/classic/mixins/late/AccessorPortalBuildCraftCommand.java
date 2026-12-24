package dev.immersiveportals.classic.mixins.late;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

import buildcraft.core.lib.network.command.CommandWriter;
import buildcraft.core.lib.network.command.PacketCommand;

@Mixin(value = PacketCommand.class, remap = false)
public interface AccessorPortalBuildCraftCommand {

    @Accessor("writer")
    CommandWriter ipclassic$writer();
}
