package dev.immersiveportals.classic.mixins.early;

import net.minecraft.client.multiplayer.WorldClient;
import net.minecraft.client.network.NetHandlerPlayClient;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.network.NetworkManager;
import net.minecraft.network.play.server.S24PacketBlockAction;
import net.minecraft.network.play.server.S35PacketUpdateTileEntity;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.world.chunk.Chunk;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.llamalad7.mixinextras.sugar.Share;
import com.llamalad7.mixinextras.sugar.ref.LocalRef;

import dev.immersiveportals.classic.client.PortalTileHandoff;
import dev.immersiveportals.classic.client.render.PortalMeshCache.SectionUpdate;
import dev.immersiveportals.classic.client.render.PortalRenderer;

@Mixin(NetHandlerPlayClient.class)
public abstract class MixinPortalChunkUpdate {

    @Inject(method = "handleBlockAction", at = @At("RETURN"), require = 0)
    private void ipclassic$initialBlockEvent(S24PacketBlockAction packet, CallbackInfo ci) {
        PortalTileHandoff.initialBlockEvent((NetHandlerPlayClient) (Object) this, packet);
    }

    @WrapOperation(
        method = "handleUpdateTileEntity",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/tileentity/TileEntity;readFromNBT(Lnet/minecraft/nbt/NBTTagCompound;)V"),
        require = 0)
    private void ipclassic$vanillaDescription(TileEntity tile, NBTTagCompound data, Operation<Void> original,
        @Local(argsOnly = true) S35PacketUpdateTileEntity packet) {
        original.call(tile, data);
        ipclassic$receivedDescription(tile, packet);
    }

    @WrapOperation(
        method = "handleUpdateTileEntity",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/tileentity/TileEntity;onDataPacket(Lnet/minecraft/network/NetworkManager;Lnet/minecraft/network/play/server/S35PacketUpdateTileEntity;)V",
            remap = false),
        require = 0)
    private void ipclassic$modDescription(TileEntity tile, NetworkManager manager, S35PacketUpdateTileEntity packet,
        Operation<Void> original) {
        original.call(tile, manager, packet);
        ipclassic$receivedDescription(tile, packet);
    }

    @Unique
    private void ipclassic$receivedDescription(TileEntity tile, S35PacketUpdateTileEntity packet) {
        if (tile.xCoord == packet.func_148856_c() && tile.yCoord == packet.func_148855_d()
            && tile.zCoord == packet.func_148854_e()
            && packet.func_148857_g() != null)
            PortalTileHandoff.receivedDescription((NetHandlerPlayClient) (Object) this, tile, packet.func_148853_f());
    }

    @WrapOperation(
        method = "handleChunkData",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/world/chunk/Chunk;fillChunk([BIIZ)V"),
        require = 0)
    private void ipclassic$readSections(Chunk chunk, byte[] data, int sections, int extra, boolean full,
        Operation<Void> original, @Share("ipclassic$sections") LocalRef<SectionUpdate> update) {
        update.set(full ? null : PortalRenderer.sectionUpdate(chunk, sections, extra));
        original.call(chunk, data, sections, extra, full);
    }

    /*
     * Only the portal cache reads the section mask. Every listener still receives the full column.
     */
    @WrapOperation(
        method = "handleChunkData",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/client/multiplayer/WorldClient;markBlockRangeForRenderUpdate(IIIIII)V"),
        require = 0)
    private void ipclassic$notifySections(WorldClient world, int x0, int y0, int z0, int x1, int y1, int z1,
        Operation<Void> original, @Share("ipclassic$sections") LocalRef<SectionUpdate> update) {
        var sections = update.get();
        try (var ignored = sections == null ? null : sections.enter(world)) {
            original.call(world, x0, y0, z0, x1, y1, z1);
        }
    }
}
