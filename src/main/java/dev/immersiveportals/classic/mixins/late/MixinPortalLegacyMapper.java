package dev.immersiveportals.classic.mixins.late;

import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;

import org.spongepowered.asm.mixin.Mixin;

import com.gtnewhorizons.modularui.api.screen.ITileWithModularUI;
import com.gtnewhorizons.modularui.common.internal.InternalUIMapper;
import com.gtnewhorizons.modularui.common.internal.wrapper.ModularUIContainer;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;

import dev.immersiveportals.classic.api.PortalStructure.Cell;
import dev.immersiveportals.classic.compat.LegacyTileMenu;
import dev.immersiveportals.classic.server.PortalTileMenus;

@Mixin(value = InternalUIMapper.class, remap = false)
public abstract class MixinPortalLegacyMapper {

    /*
     * Only the registered tile factories interpret x, y and z as the device behind this particular widget tree.
     */
    @WrapMethod(method = "getServerGuiElement")
    private Object ipclassic$owner(int id, EntityPlayer player, World world, int x, int y, int z,
        Operation<Object> original) {
        var tile = world instanceof WorldServer server && player instanceof EntityPlayerMP
            && player.worldObj == world
            && PortalTileMenus.opening() == null
            && LegacyTileMenu.tileFactory(id) ? new Cell(server, x, y, z).tile() : null;
        var result = original.call(id, player, world, x, y, z);
        if (tile instanceof ITileWithModularUI && result instanceof ModularUIContainer menu
            && menu instanceof LegacyTileMenu.Native binding) {
            var context = menu.getContext();
            if (!context.clientOnly && context.getContainer() == menu && context.getPlayer() == player)
                binding.ipclassic$remember(tile);
        }
        return result;
    }
}
