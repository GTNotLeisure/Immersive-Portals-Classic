package dev.immersiveportals.classic.mixins.late;

import java.util.List;

import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.item.ItemStack;
import net.minecraft.world.World;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import com.glodblock.github.inventory.item.WirelessMagnet;
import com.glodblock.github.util.Util;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;

import dev.immersiveportals.classic.travel.PortalMagnet;

@Mixin(value = WirelessMagnet.class, remap = false)
public abstract class MixinPortalWirelessMagnet {

    @WrapOperation(
        method = "doMagnet",
        at = @At(
            value = "INVOKE",
            target = "Lcom/glodblock/github/inventory/item/WirelessMagnet;getEntitiesInRange(Ljava/lang/Class;Lnet/minecraft/world/World;IIII)Ljava/util/List;"))
    private static List<?> ipclassic$collect(Class<?> type, World world, int x, int y, int z, int range,
        Operation<List<?>> original, @Local(argsOnly = true) EntityPlayer player,
        @Local(argsOnly = true) ItemStack tool) {
        var local = original.call(type, world, x, y, z, range);
        if (!world.isRemote && player.worldObj == world) {
            var mode = WirelessMagnet.getMode(tool);
            if (mode != WirelessMagnet.Mode.Off) {
                PortalMagnet.terminal(player, type, tool, local, x, y, z, range, entity -> true, hit -> {
                    var terminal = Util.getUltraWirelessTerm(player);
                    return terminal != null && terminal.getRight() == tool
                        && !player.isSneaking()
                        && WirelessMagnet.getMode(tool) == mode;
                });
            }
        }
        return local;
    }
}
