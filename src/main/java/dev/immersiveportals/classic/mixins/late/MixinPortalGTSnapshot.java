package dev.immersiveportals.classic.mixins.late;

import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.tileentity.TileEntity;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;

import dev.immersiveportals.classic.client.RemoteBlocks;
import dev.immersiveportals.classic.client.RemoteTiles;
import gregtech.api.interfaces.metatileentity.IMetaTileEntity;
import gregtech.api.metatileentity.CommonBaseMetaTileEntity;

@Mixin(value = CommonBaseMetaTileEntity.class, remap = false)
public abstract class MixinPortalGTSnapshot implements RemoteTiles.Incremental {

    @Override
    public boolean ipclassic$awaitingDescription() {
        var host = (CommonBaseMetaTileEntity) (Object) this;
        var machine = host.getMetaTileEntity();
        return host.getMetaTileID() <= 0 || !host.canAccessData()
            || machine == null
            || machine.getBaseMetaTileEntity() != host;
    }

    /*
     * GT prefixes the public S35 stream with a big-endian machine ID. Native decoding owns the remaining fields.
     */
    @Override
    public boolean ipclassic$acceptsDescription(int action, NBTTagCompound data) {
        if (action != 0) return false;
        var bytes = data.getByteArray("X");
        if (bytes.length < Short.BYTES) return false;
        int id = (bytes[0] & 255) << 8 | bytes[1] & 255;
        var host = (CommonBaseMetaTileEntity) (Object) this;
        return id > 0 && id == host.getMetaTileID() && !ipclassic$awaitingDescription();
    }

    @WrapWithCondition(
        method = "readDescriptionBuffer",
        at = @At(
            value = "INVOKE",
            target = "Lgregtech/api/interfaces/metatileentity/IMetaTileEntity;onClientSoundStateChanged()V"),
        require = 0)
    private boolean ipclassic$liveDescription(IMetaTileEntity machine) {
        return !(((TileEntity) (Object) this).getWorldObj() instanceof RemoteBlocks);
    }
}
