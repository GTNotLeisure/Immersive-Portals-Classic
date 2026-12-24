package dev.immersiveportals.classic.mixins.late;

import net.blay09.mods.waystones.block.TileWaystone;
import net.blay09.mods.waystones.client.gui.GuiWarpStone;
import net.blay09.mods.waystones.util.WaystoneEntry;
import net.blay09.mods.waystones.util.WaystoneXpCost;
import net.minecraft.entity.player.EntityPlayer;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;

import dev.immersiveportals.classic.client.MenuWorld;

@Mixin(value = GuiWarpStone.class, remap = false)
public abstract class MixinPortalWaystoneSelection {

    @WrapOperation(
        method = "updateList",
        at = @At(
            value = "INVOKE",
            target = "Lnet/blay09/mods/waystones/util/WaystoneXpCost;getXpCost(Lnet/blay09/mods/waystones/block/TileWaystone;Lnet/blay09/mods/waystones/util/WaystoneEntry;Lnet/minecraft/entity/player/EntityPlayer;)I"))
    private int ipclassic$cost(TileWaystone from, WaystoneEntry to, EntityPlayer player, Operation<Integer> original) {
        return from != null && from.getWorldObj() instanceof MenuWorld ? WaystoneXpCost.getXpCost(player, to)
            : original.call(from, to, player);
    }

    @WrapOperation(
        method = "updateList",
        at = @At(
            value = "INVOKE",
            target = "Lnet/blay09/mods/waystones/util/WaystoneEntry;tileAndEntryShareCoords(Lnet/blay09/mods/waystones/util/WaystoneEntry;Lnet/blay09/mods/waystones/block/TileWaystone;)Z"))
    private boolean ipclassic$source(WaystoneEntry entry, TileWaystone tile, Operation<Boolean> original) {
        if (tile != null && tile.getWorldObj() instanceof MenuWorld world
            && world.provider.dimensionId != entry.getDimensionId()) return false;
        return original.call(entry, tile);
    }
}
