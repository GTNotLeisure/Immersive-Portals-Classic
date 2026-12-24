package dev.immersiveportals.classic.mixins.late;

import java.util.List;
import java.util.function.Predicate;

import net.minecraft.entity.Entity;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.item.ItemStack;
import net.minecraft.util.AxisAlignedBB;
import net.minecraft.world.World;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.llamalad7.mixinextras.sugar.Share;
import com.llamalad7.mixinextras.sugar.ref.LocalRef;

import WayofTime.alchemicalWizardry.api.items.interfaces.IBindable;
import WayofTime.alchemicalWizardry.common.items.armour.BoundArmour;
import WayofTime.alchemicalWizardry.common.items.sigil.SigilOfMagnetism;
import WayofTime.alchemicalWizardry.common.items.sigil.holding.SigilOfHolding;
import dev.immersiveportals.classic.travel.PickupReach;
import dev.immersiveportals.classic.travel.PortalMagnet;

@Mixin(value = SigilOfMagnetism.class, remap = false)
public abstract class MixinPortalBloodMagnet {

    @WrapOperation(
        method = { "onUpdate", "func_77663_a" },
        at = @At(
            value = "INVOKE",
            remap = true,
            target = "Lnet/minecraft/world/World;getEntitiesWithinAABB(Ljava/lang/Class;Lnet/minecraft/util/AxisAlignedBB;)Ljava/util/List;"))
    private List<?> ipclassic$sigil(World world, Class<?> type, AxisAlignedBB bounds, Operation<List<?>> original,
        @Local(argsOnly = true) ItemStack sigil, @Local(argsOnly = true) Entity holder,
        @Local(argsOnly = true) int slot, @Share("ipclassic$source") LocalRef<Predicate<PickupReach>> source) {
        var local = original.call(world, type, bounds);
        if (holder instanceof EntityPlayerMP player && player.worldObj == world
            && !world.isRemote
            && slot >= 0
            && slot < player.inventory.mainInventory.length) {
            var magnet = PortalMagnet.project(player, type, bounds, sigil, local, false);
            if (magnet != null) {
                if (source.get() == null) source.set(ipclassic$inventory(player, slot, sigil));
                magnet.collectAll(false, entity -> true, source.get());
            }
        }
        return local;
    }

    @WrapOperation(
        method = "onArmourUpdate",
        at = @At(
            value = "INVOKE",
            remap = true,
            target = "Lnet/minecraft/world/World;getEntitiesWithinAABB(Ljava/lang/Class;Lnet/minecraft/util/AxisAlignedBB;)Ljava/util/List;"))
    private List<?> ipclassic$armor(World world, Class<?> type, AxisAlignedBB bounds, Operation<List<?>> original,
        @Local(argsOnly = true) ItemStack sigil, @Local(argsOnly = true) EntityPlayer wearer,
        @Share("ipclassic$source") LocalRef<Predicate<PickupReach>> source) {
        var local = original.call(world, type, bounds);
        if (wearer instanceof EntityPlayerMP player && player.worldObj == world && !world.isRemote) {
            var magnet = PortalMagnet.project(player, type, bounds, sigil, local, false);
            if (magnet != null) {
                if (source.get() == null) source.set(ipclassic$worn(player, sigil));
                magnet.collectAll(false, entity -> true, source.get());
            }
        }
        return local;
    }

    @Unique
    private static Predicate<PickupReach> ipclassic$inventory(EntityPlayerMP player, int slot, ItemStack sigil) {
        var parent = player.inventory.mainInventory[slot];
        if (parent == sigil) return hit -> player.inventory.mainInventory[slot] == sigil && sigil.hasTagCompound()
            && IBindable.isActive(sigil);
        if (parent == null || !parent.hasTagCompound()
            || !(parent.getItem() instanceof SigilOfHolding)
            || !ipclassic$contains(SigilOfHolding.getInternalInventory(parent), sigil)) return hit -> false;
        var before = parent.copy();
        return hit -> player.inventory.mainInventory[slot] == parent && sigil.hasTagCompound()
            && IBindable.isActive(sigil)
            && ItemStack.areItemStacksEqual(parent, before)
            && hit.permitsTool(parent);
    }

    @Unique
    private static Predicate<PickupReach> ipclassic$worn(EntityPlayerMP player, ItemStack sigil) {
        var armor = player.inventory.armorInventory;
        int found = -1;
        for (int i = 0; i < armor.length; i++) {
            var stack = armor[i];
            if (stack == null || !stack.hasTagCompound()
                || !(stack.getItem() instanceof BoundArmour bound)
                || !ipclassic$contains(bound.getInternalInventory(stack), sigil)) continue;
            if (found >= 0) return hit -> false;
            found = i;
        }
        if (found < 0) return hit -> false;
        int slot = found;
        var parent = armor[slot];
        var before = parent.copy();
        return hit -> player.inventory.armorInventory[slot] == parent && ItemStack.areItemStacksEqual(parent, before)
            && hit.permitsTool(parent);
    }

    @Unique
    private static boolean ipclassic$contains(ItemStack[] contents, ItemStack sigil) {
        if (contents == null) return false;
        for (var child : contents) {
            if (child != null && child.getTagCompound() == sigil.getTagCompound()
                && ItemStack.areItemStacksEqual(child, sigil)) return true;
        }
        return false;
    }
}
