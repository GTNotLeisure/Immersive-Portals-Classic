package dev.immersiveportals.classic.mixins.late;

import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.inventory.IInventory;
import net.minecraft.network.NetHandlerPlayServer;
import net.minecraft.network.Packet;
import net.minecraft.network.play.server.S35PacketUpdateTileEntity;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.world.World;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;

import dev.immersiveportals.classic.compat.CraftingStationMenu;
import dev.immersiveportals.classic.mixins.early.AccessorPortalTileDescription;
import dev.immersiveportals.classic.server.PortalTileMenus;
import tconstruct.tools.logic.CraftingStationLogic;

@Mixin(value = CraftingStationLogic.class, remap = false)
public abstract class MixinPortalCraftingStation {

    @WrapOperation(
        method = "getGuiContainer",
        at = @At(
            value = "INVOKE",
            remap = true,
            target = "Lnet/minecraft/world/World;getTileEntity(III)Lnet/minecraft/tileentity/TileEntity;"))
    private TileEntity ipclassic$neighbor(World world, int x, int y, int z, Operation<TileEntity> original) {
        if (PortalTileMenus.opening() instanceof CraftingStationMenu menu && menu.selecting(this)
            && !world.blockExists(x, y, z)) return null;
        return original.call(world, x, y, z);
    }

    @WrapOperation(
        method = "getGuiContainer",
        at = @At(
            value = "INVOKE",
            remap = true,
            target = "Lnet/minecraft/inventory/IInventory;isUseableByPlayer(Lnet/minecraft/entity/player/EntityPlayer;)Z"))
    private boolean ipclassic$select(IInventory inventory, EntityPlayer player, Operation<Boolean> original) {
        if (player instanceof EntityPlayerMP server && PortalTileMenus.opening() instanceof CraftingStationMenu menu
            && menu.selecting(this)) return menu.candidate(server, inventory, () -> original.call(inventory, player));
        return original.call(inventory, player);
    }

    /*
     * The layout must reach the isolated menu before construction, without updating the player's current world.
     */
    @WrapWithCondition(
        method = "getGuiContainer",
        at = @At(
            value = "INVOKE",
            remap = true,
            target = "Lnet/minecraft/network/NetHandlerPlayServer;sendPacket(Lnet/minecraft/network/Packet;)V"))
    private boolean ipclassic$layout(NetHandlerPlayServer connection, Packet message) {
        if (!(PortalTileMenus.opening() instanceof CraftingStationMenu menu) || !menu.selecting(this)
            || !(message instanceof S35PacketUpdateTileEntity data)
            || !((AccessorPortalTileDescription) data).ipclassic$description()
                .getBoolean("CraftingStationGui"))
            return true;
        menu.bind(connection.playerEntity, data);
        return false;
    }
}
