package dev.immersiveportals.classic.mixins.late;

import net.minecraft.network.PacketBuffer;
import net.minecraft.tileentity.TileEntity;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.cleanroommc.modularui.value.sync.ModularSyncManager;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;

import dev.immersiveportals.classic.compat.MachineMenus.GuardedSync;
import dev.immersiveportals.classic.compat.ModularMenus;

@Mixin(value = ModularSyncManager.class, remap = false)
public abstract class MixinPortalModularSync implements GuardedSync {

    @Unique
    private boolean ipclassic$bound;

    @Unique
    private TileEntity ipclassic$owner;

    @Inject(method = "onOpen", at = @At("RETURN"))
    private void ipclassic$remember(CallbackInfo callback) {
        if (!ipclassic$bound) ipclassic$owner = ModularMenus.capture((ModularSyncManager) (Object) this);
    }

    @Inject(method = "onClose", at = @At("RETURN"))
    private void ipclassic$release(CallbackInfo callback) {
        ipclassic$owner = null;
    }

    @Override
    public TileEntity ipclassic$owner() {
        return ipclassic$owner;
    }

    @Override
    public void ipclassic$bind() {
        ipclassic$bound = true;
    }

    @Override
    public boolean ipclassic$bound() {
        return ipclassic$bound;
    }

    @WrapMethod(method = "receiveWidgetUpdate", remap = false)
    private void ipclassic$widget(String panel, String key, boolean action, int id, PacketBuffer buffer,
        Operation<Void> original) {
        var manager = (ModularSyncManager) (Object) this;
        if (!ipclassic$bound && !(manager.getContainer()
            .getGuiData() instanceof ModularMenus.Remote)) original.call(panel, key, action, id, buffer);
        else ModularMenus.widget(manager, () -> original.call(panel, key, action, id, buffer));
    }
}
