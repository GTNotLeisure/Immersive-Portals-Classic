package dev.immersiveportals.classic.mixins.late;

import net.minecraft.entity.player.EntityPlayer;

import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.cleanroommc.modularui.network.ModularNetworkSide;
import com.cleanroommc.modularui.network.packets.PacketSyncHandler;
import com.cleanroommc.modularui.value.sync.ModularSyncManager;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;

import dev.immersiveportals.classic.compat.ModularMenus;
import dev.immersiveportals.classic.compat.ModularMenus.Network;
import it.unimi.dsi.fastutil.ints.Int2ReferenceOpenHashMap;
import it.unimi.dsi.fastutil.objects.Reference2IntOpenHashMap;

@Mixin(value = ModularNetworkSide.class, remap = false)
public abstract class MixinPortalModularNetwork implements Network {

    @Shadow
    @Final
    private Int2ReferenceOpenHashMap<ModularSyncManager> activeScreens;

    @Shadow
    @Final
    private Reference2IntOpenHashMap<ModularSyncManager> inverseActiveScreens;

    @Override
    public ModularSyncManager ipclassic$manager(int id) {
        return activeScreens.get(id);
    }

    /*
     * Release only this attempt's two indices if initialization stopped before onOpen.
     */
    @Override
    public void ipclassic$discard(int id, ModularSyncManager manager) {
        if (activeScreens.get(id) != manager) return;
        activeScreens.remove(id);
        inverseActiveScreens.removeInt(manager);
        if (manager.isOpen()) manager.onClose();
        if (manager.isClosed()) manager.dispose();
    }

    @Override
    public boolean ipclassic$active(ModularSyncManager manager) {
        return inverseActiveScreens.containsKey(manager)
            && activeScreens.get(inverseActiveScreens.getInt(manager)) == manager;
    }

    @Inject(method = "receivePacket", at = @At("HEAD"), cancellable = true)
    private void ipclassic$sender(EntityPlayer player, PacketSyncHandler packet, CallbackInfo callback) {
        if (!ModularMenus.current(player, activeScreens.get(packet.networkId))) callback.cancel();
    }

    /*
     * A delayed close may dispose its old sync manager, but must leave a newer container alone.
     */
    @WrapOperation(
        method = "closeContainer(IZLnet/minecraft/entity/player/EntityPlayer;Z)V",
        at = @At(
            value = "INVOKE",
            target = "Lcom/cleanroommc/modularui/network/ModularNetworkSide;closeContainer(Lnet/minecraft/entity/player/EntityPlayer;)V"))
    private void ipclassic$closeWindow(ModularNetworkSide network, EntityPlayer player, Operation<Void> original,
        int networkId, boolean dispose, EntityPlayer owner, boolean sync) {
        var manager = activeScreens.get(networkId);
        if (manager != null && ModularMenus.current(player, manager)) original.call(network, player);
    }

    @Inject(
        method = "reopen(Lnet/minecraft/entity/player/EntityPlayer;Lcom/cleanroommc/modularui/value/sync/ModularSyncManager;Z)V",
        at = @At("HEAD"),
        cancellable = true)
    private void ipclassic$disableStaleWindow(EntityPlayer player, ModularSyncManager manager, boolean sync,
        CallbackInfo callback) {
        if (manager == null || ModularMenus.bound(player.openContainer) || ModularMenus.bound(manager.getContainer()))
            callback.cancel();
    }
}
