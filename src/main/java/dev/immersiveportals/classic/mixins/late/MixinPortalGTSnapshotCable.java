package dev.immersiveportals.classic.mixins.late;

import net.minecraft.tileentity.TileEntity;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import dev.immersiveportals.classic.client.RemoteBlocks;
import gregtech.api.metatileentity.BaseMetaPipeEntity;

@Mixin(value = BaseMetaPipeEntity.class, remap = false)
public abstract class MixinPortalGTSnapshotCable {

    @Inject(method = "initializeManagedCableOnClient", at = @At("HEAD"), cancellable = true, require = 0)
    private void ipclassic$renderOnly(CallbackInfo ci) {
        // The stream already supplies connections and cover IDs. A first tick would request cover data
        // using the live player's dimension and coordinates from a different world.
        if (((TileEntity) (Object) this).getWorldObj() instanceof RemoteBlocks) ci.cancel();
    }
}
