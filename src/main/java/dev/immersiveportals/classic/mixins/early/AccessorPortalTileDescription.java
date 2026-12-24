package dev.immersiveportals.classic.mixins.early;

import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.network.play.server.S35PacketUpdateTileEntity;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(S35PacketUpdateTileEntity.class)
public interface AccessorPortalTileDescription {

    @Accessor("field_148859_d")
    int ipclassic$action();

    @Accessor("field_148860_e")
    NBTTagCompound ipclassic$description();
}
