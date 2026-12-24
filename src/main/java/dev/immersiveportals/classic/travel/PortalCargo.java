package dev.immersiveportals.classic.travel;

import java.util.ArrayList;
import java.util.Objects;

import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.item.EntityBoat;
import net.minecraft.entity.item.EntityFallingBlock;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.entity.item.EntityMinecart;
import net.minecraft.entity.item.EntityXPOrb;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.inventory.IInventory;
import net.minecraft.inventory.Slot;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.world.WorldServer;

import dev.immersiveportals.classic.compat.CollectibleItems;
import dev.immersiveportals.classic.mixins.early.AccessorPortalEquipment;
import dev.immersiveportals.classic.mixins.early.AccessorPortalHorse;
import dev.immersiveportals.classic.mixins.early.AccessorPortalPotion;

public class PortalCargo {

    public interface Carrier {

        /**
         * Return the previous policy so the surviving instance can inherit it.
         */
        public boolean ipclassic$setCargoDrops(boolean enabled);
    }

    private static class ReservedDrops extends ArrayList<EntityItem> {

        private final boolean capture;
        private ArrayList<EntityItem> previous;

        private ReservedDrops(Entity entity) {
            capture = entity.captureDrops;
            previous = entity.capturedDrops;
        }

        private void commit(Entity source, Entity target) {
            target.captureDrops = capture;
            target.capturedDrops = previous;
            previous = null;
            source.captureDrops = true;
            source.capturedDrops = this;
        }
    }

    private PortalCargo() {}

    public static boolean reserved(Entity entity) {
        return entity.capturedDrops instanceof ReservedDrops;
    }

    private static boolean vehicle(Entity entity) {
        return entity instanceof EntityMinecart || entity instanceof EntityBoat || PortalRelations.newBoat(entity);
    }

    private static boolean ownsDrops(Entity entity) {
        return entity instanceof EntityLivingBase ? !(entity instanceof EntityPlayer) : vehicle(entity);
    }

    public static void reserve(Entity copy) {
        if (!ownsDrops(copy)) return;
        /**
         * The source owns equipment, inventory and death drops until every provisional join succeeds.
         */
        copy.capturedDrops = new ReservedDrops(copy);
        copy.captureDrops = true;
        if (copy instanceof Carrier carrier) carrier.ipclassic$setCargoDrops(false);
    }

    public static void commit(Entity source, Entity target) {
        if (target.capturedDrops instanceof ReservedDrops drops) drops.commit(source, target);
        if (source instanceof Carrier original && target instanceof Carrier moved)
            moved.ipclassic$setCargoDrops(original.ipclassic$setCargoDrops(false));
    }

    public static NBTTagCompound detached(Entity target, NBTTagCompound data) {
        // ForgeData and stack tags can still point at the source. Extended properties load during readFromNBT.
        var detached = (NBTTagCompound) data.copy();
        detached.setInteger("Dimension", target.worldObj.provider.dimensionId);
        // Transfer each member once. Coordinates and dimension IDs stored inside mod-owned tags are opaque.
        detached.removeTag("Riding");
        return detached;
    }

    public static boolean matches(Entity source, Entity target, boolean restoring) {
        /**
         * Another drop owner can hold references to the original capture list across a synchronous callback.
         */
        if (ownsDrops(target) && (source.captureDrops || !source.capturedDrops.isEmpty()
            || !reserved(target)
            || !target.captureDrops
            || !target.capturedDrops.isEmpty())) return false;
        if (!restoring && !PortalProjectiles.matchesExplosive(source, target)) return false;
        if (source instanceof EntityFallingBlock falling)
            return target instanceof EntityFallingBlock moved && PortalFallingBlocks.matches(falling, moved);
        if (source instanceof AccessorPortalPotion potion) {
            if (!(target instanceof AccessorPortalPotion moved)) return false;
            var before = potion.ipclassic$getPotion();
            /**
             * Survival consumes the last bottle before passing that same zero-count effect stack to EntityPotion.
             */
            return before != null && before.getItem() != null
                && before.stackSize >= 0
                && slot(before, moved.ipclassic$getPotion(), restoring, Byte.MAX_VALUE);
        }
        if (source instanceof EntityItem item) {
            if (!(target instanceof EntityItem moved)) return false;
            var before = CollectibleItems.stack(item);
            var after = CollectibleItems.stack(moved);
            return independentStack(before, after) && before.stackSize > 0
                && ItemStack.areItemStacksEqual(before, after)
                && item.age == moved.age
                && item.lifespan == moved.lifespan
                && item.delayBeforeCanPickup == moved.delayBeforeCanPickup
                && item.hoverStart == moved.hoverStart
                && Objects.equals(item.func_145798_i(), moved.func_145798_i())
                && Objects.equals(item.func_145800_j(), moved.func_145800_j());
        }
        if (source instanceof EntityXPOrb orb)
            return target instanceof EntityXPOrb moved && orb.xpValue == moved.xpValue
                && orb.width == moved.width
                && orb.height == moved.height
                && orb.yOffset == moved.yOffset
                && orb.xpOrbAge == moved.xpOrbAge
                && orb.xpColor == moved.xpColor
                && orb.field_70532_c == moved.field_70532_c;
        if (source instanceof AccessorPortalEquipment living) {
            if (!(target instanceof AccessorPortalEquipment moved)) return false;
            var before = living.ipclassic$equipment();
            var after = moved.ipclassic$equipment();
            if (before == null || after == null || before == after || before.length != after.length) return false;
            for (int i = 0; i < before.length; i++) {
                if (!slot(before[i], after[i], restoring, Byte.MAX_VALUE)) return false;
            }
        }
        var cargo = inventory(source);
        var copy = inventory(target);
        if (cargo == null || copy == null) return cargo == copy;
        if (cargo == copy || !(source.worldObj instanceof WorldServer world) || viewed(world, cargo, copy))
            return false;
        /**
         * A custom vehicle may initialize its own slots on attachment or world join. Compare them after the join.
         */
        if (restoring && cargo == source && !(source instanceof Carrier)) return true;
        int size = cargo.getSizeInventory();
        if (size < 0 || size != copy.getSizeInventory()) return false;
        int limit = restoring ? Math.min(Byte.MAX_VALUE, copy.getInventoryStackLimit()) : 0;
        for (int i = 0; i < size; i++) {
            if (!slot(cargo.getStackInSlot(i), copy.getStackInSlot(i), restoring, limit)) return false;
        }
        return true;
    }

    private static IInventory inventory(Entity entity) {
        if (entity instanceof AccessorPortalHorse horse) return horse.ipclassic$horseChest();
        if (!(entity instanceof IInventory cargo)) return null;
        return vehicle(entity) ? cargo : null;
    }

    private static boolean viewed(WorldServer world, IInventory cargo, IInventory copy) {
        // A remote viewer can be in a different dimension. A surviving menu must never edit the retired copy.
        for (var player : world.func_73046_m()
            .getConfigurationManager().playerEntityList) {
            var menu = player.openContainer;
            if (menu == null || menu == player.inventoryContainer) continue;
            for (Slot slot : menu.inventorySlots) {
                if (slot.inventory == cargo || slot.inventory == copy) return true;
            }
        }
        return false;
    }

    private static boolean slot(ItemStack before, ItemStack after, boolean restoring, int limit) {
        if (before == null || after == null) return before == after;
        if (!independentStack(before, after)) return false;
        // Count is signed in NBT. AnimalChest also clamps items to its inventory limit on insertion.
        if (restoring && before.stackSize > limit) after.stackSize = before.stackSize;
        return ItemStack.areItemStacksEqual(before, after);
    }

    private static boolean independentStack(ItemStack before, ItemStack after) {
        return before != null && after != null
            && before != after
            && (before.stackTagCompound == null || before.stackTagCompound != after.stackTagCompound);
    }

    public static boolean copyItem(EntityItem source, EntityItem target) {
        var stack = CollectibleItems.stack(source);
        if (stack == null || stack.stackSize <= 0) return false;
        if (stack.stackSize > Byte.MAX_VALUE) {
            // 1.7.10 and EndlessIDs both encode Count as a signed byte. A nonpositive count kills the copy on read.
            var data = new NBTTagCompound();
            source.writeToNBT(data);
            data = detached(target, data);
            data.getCompoundTag("Item")
                .setByte("Count", (byte) 1);
            target.readFromNBT(data);
        } else {
            if (!((PortalMotion.VanillaPortalState) target).ipclassic$copyDetached(source)) return false;
        }
        // Keep the complete stack, including GT metadata and an independent copy of the item's tags.
        target.setEntityItemStack(stack.copy());
        target.age = source.age;
        target.lifespan = source.lifespan;
        target.delayBeforeCanPickup = source.delayBeforeCanPickup;
        target.hoverStart = source.hoverStart;
        return true;
    }
}
