package dev.immersiveportals.classic.mixins.late;

import java.util.List;

import net.minecraft.entity.item.EntityItem;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.item.ItemStack;
import net.minecraft.world.World;
import net.minecraftforge.common.util.Constants;
import net.p455w0rd.wirelesscraftingterminal.common.utils.RandomUtils;
import net.p455w0rd.wirelesscraftingterminal.items.ItemMagnet;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;

import appeng.api.storage.data.IAEStack;
import dev.immersiveportals.classic.travel.PortalMagnet;
import dev.immersiveportals.classic.travel.PortalPickup;

@Mixin(value = ItemMagnet.class, remap = false)
public abstract class MixinPortalTerminalMagnet {

    @WrapOperation(
        method = "doMagnet",
        at = @At(
            value = "INVOKE",
            target = "Lnet/p455w0rd/wirelesscraftingterminal/items/ItemMagnet;getEntitiesInRange(Ljava/lang/Class;Lnet/minecraft/world/World;IIII)Ljava/util/List;"))
    private List<?> ipclassic$collect(Class<?> type, World world, int x, int y, int z, int range,
        Operation<List<?>> original, @Local(argsOnly = true) EntityPlayer player,
        @Local(argsOnly = true, ordinal = 0) ItemStack tool, @Local(argsOnly = true, ordinal = 1) ItemStack terminal) {
        var local = original.call(type, world, x, y, z, range);
        if (!world.isRemote && player.worldObj == world) PortalMagnet.terminal(
            player,
            type,
            tool,
            local,
            x,
            y,
            z,
            range,
            entity -> !(entity instanceof EntityItem item) || !player.getCommandSenderName()
                .equals(item.func_145800_j()),
            hit -> ipclassic$installed(player, terminal, tool) && hit.permitsTool(terminal));
        return local;
    }

    @Unique
    private static boolean ipclassic$installed(EntityPlayer player, ItemStack terminal, ItemStack tool) {
        if (terminal == null || !terminal.hasTagCompound()
            || RandomUtils.getWirelessTerm(player.inventory) != terminal
            || !(tool.getItem() instanceof ItemMagnet magnet)
            || !magnet.isActivated(tool)
            || player.isSneaking()) return false;
        var slot = terminal.getTagCompound()
            .getTagList("MagnetSlot", Constants.NBT.TAG_COMPOUND);
        return slot.tagCount() == 1
            && ItemStack.areItemStacksEqual(tool, ItemStack.loadItemStackFromNBT(slot.getCompoundTagAt(0)));
    }

    @ModifyExpressionValue(
        method = "doInject",
        at = @At(
            value = "INVOKE",
            target = "Lappeng/util/Platform;poweredInsert(Lappeng/api/networking/energy/IEnergySource;Lappeng/api/storage/IMEInventory;Lappeng/api/storage/data/IAEStack;Lappeng/api/networking/security/BaseActionSource;)Lappeng/api/storage/data/IAEStack;"),
        require = 1)
    private IAEStack<?> ipclassic$meRemainder(IAEStack<?> remainder, @Local(argsOnly = true) EntityItem item,
        @Local(argsOnly = true) EntityPlayer player, @Local(argsOnly = true) int offered,
        @Local(argsOnly = true) ItemStack stack) {
        if (remainder != null && PortalPickup.collecting(item, player)
            && item.getDataWatcher()
                .getWatchableObjectItemStack(10) == stack) {
            long left = remainder.getStackSize();
            if (left >= 0 && left < offered && left < stack.stackSize) stack.stackSize = (int) left;
        }
        return remainder;
    }
}
