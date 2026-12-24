package dev.immersiveportals.classic.server;

import net.minecraft.block.Block;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.item.Item;
import net.minecraft.item.ItemBlock;
import net.minecraft.item.ItemStack;
import net.minecraft.network.play.server.S09PacketHeldItemChange;
import net.minecraft.tileentity.TileEntityFlowerPot;
import net.minecraft.util.MathHelper;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;

import dev.immersiveportals.classic.api.PortalStructure.Cell;
import dev.immersiveportals.classic.compat.Protection;
import dev.immersiveportals.classic.portal.PortalRay;
import dev.immersiveportals.classic.server.PortalInteraction.Target;

public class PortalPick {

    private static final ThreadLocal<Target> PICKING = new ThreadLocal<>();

    private PortalPick() {}

    public static Target current(Block block, World world, int x, int y, int z) {
        var target = PICKING.get();
        return target != null && target.block() == block && target.world() == world && target.atBlock(x, y, z) ? target
            : null;
    }

    private static ItemStack pickBlock(Target target) {
        var hit = target.hit();
        var world = target.world();
        var player = target.player();
        PICKING.set(target);
        try {
            return target.block()
                .getPickBlock(PortalRay.copyHit(hit), world, hit.blockX, hit.blockY, hit.blockZ, player);
        } catch (LinkageError unavailable) {
            return target.currentBlock(false) && allowed(target) ? blockStack(target) : null;
        } finally {
            PICKING.remove();
        }
    }

    private static boolean allowed(Target target) {
        var player = target.player();
        var world = target.world();
        var hit = target.hit();
        var entity = hit.entityHit;
        if (entity == null)
            return PortalInteraction.canAccess(target) && Protection.allowItem(player, world, hit.blockX, hit.blockZ);
        int x = MathHelper.floor_double(entity.posX);
        int y = MathHelper.floor_double(entity.posY);
        int z = MathHelper.floor_double(entity.posZ);
        return player.theItemInWorldManager.isCreative() && entity.isEntityAlive()
            && entity.worldObj == world
            && world.getEntityByID(entity.getEntityId()) == entity
            && Cell.loadedColumn(world, x >> 4, z >> 4) != null
            && Protection.allowUse(player, world, x, y, z)
            && Protection.allowItem(player, world, x, z);
    }

    public static void pick(Target target) {
        if (PICKING.get() != null) return;
        var player = target.player();
        var inventory = player.inventory;
        int selected = inventory.currentItem;
        var held = player.getHeldItem();
        var before = ItemStack.copyItemStack(held);
        var mode = player.theItemInWorldManager.getGameType();
        if (!allowed(target)) return;
        var hit = target.hit();
        ItemStack picked;
        try {
            picked = hit.entityHit == null ? pickBlock(target) : hit.entityHit.getPickedResult(PortalRay.copyHit(hit));
        } catch (LinkageError unavailable) {
            return;
        }
        if (picked == null || picked.getItem() == null
            || picked.stackSize <= 0
            || !target.routeOpen()
            || !(hit.entityHit == null ? target.currentBlock(false) : target.menuCurrent())
            || !allowed(target)
            || player.inventory != inventory
            || inventory.currentItem != selected
            || player.getHeldItem() != held
            || !ItemStack.areItemStacksEqual(held, before)
            || player.openContainer != player.inventoryContainer
            || player.isUsingItem()
            || player.theItemInWorldManager.getGameType() != mode) return;
        int slot = -1;
        for (int i = 0; i < 9; i++) {
            var stack = inventory.getStackInSlot(i);
            if (stack != null && stack.isItemEqual(picked) && ItemStack.areItemStackTagsEqual(stack, picked)) {
                slot = i;
                break;
            }
        }
        if (slot < 0) {
            if (!mode.isCreative()) return;
            slot = inventory.getFirstEmptyStack();
            if (slot < 0 || slot >= 9) slot = inventory.currentItem;
            var copy = picked.copy();
            copy.stackSize = 1;
            inventory.setInventorySlotContents(slot, copy);
        }
        inventory.currentItem = slot;
        player.playerNetServerHandler.sendPacket(new S09PacketHeldItemChange(slot));
    }

    /**
     * Read a block's item variant without invoking client-only Forge picking or copying tile data.
     */
    public static ItemStack blockStack(Target target) {
        var hit = target.hit();
        if (hit.entityHit != null || !PortalInteraction.canAccess(target)) return null;
        int x = hit.blockX, y = hit.blockY, z = hit.blockZ;
        var world = target.world();
        var block = world.getBlock(x, y, z);
        if (block.isAir(world, x, y, z)) return null;
        var item = pickItem(block, world, x, y, z);
        if (item == null) return null;
        var variant = item instanceof ItemBlock && block != Blocks.flower_pot ? Block.getBlockFromItem(item) : block;
        return new ItemStack(item, 1, variant.getDamageValue(world, x, y, z));
    }

    private static Item pickItem(Block block, WorldServer world, int x, int y, int z) {
        if (block == Blocks.mob_spawner || block == Blocks.dragon_egg
            || block == Blocks.end_portal
            || block == Blocks.portal
            || block == Blocks.piston_extension) return null;
        if (block == Blocks.piston_head) {
            return Item
                .getItemFromBlock((world.getBlockMetadata(x, y, z) & 8) == 0 ? Blocks.piston : Blocks.sticky_piston);
        }
        if (block == Blocks.flower_pot) {
            if (world.getTileEntity(x, y, z) instanceof TileEntityFlowerPot pot && pot.getFlowerPotItem() != null)
                return pot.getFlowerPotItem();
            return Items.flower_pot;
        }
        if (block == Blocks.wheat) return Items.wheat_seeds;
        if (block == Blocks.potatoes) return Items.potato;
        if (block == Blocks.carrots) return Items.carrot;
        if (block == Blocks.melon_stem) return Items.melon_seeds;
        if (block == Blocks.pumpkin_stem) return Items.pumpkin_seeds;
        if (block == Blocks.nether_wart) return Items.nether_wart;
        if (block == Blocks.cocoa) return Items.dye;
        if (block == Blocks.reeds) return Items.reeds;
        if (block == Blocks.cake) return Items.cake;
        if (block == Blocks.tripwire) return Items.string;
        if (block == Blocks.farmland) return Item.getItemFromBlock(Blocks.dirt);
        if (block == Blocks.brown_mushroom_block) return Item.getItemFromBlock(Blocks.brown_mushroom);
        if (block == Blocks.red_mushroom_block) return Item.getItemFromBlock(Blocks.red_mushroom);
        if (block == Blocks.lit_furnace) return Item.getItemFromBlock(Blocks.furnace);
        if (block == Blocks.lit_redstone_ore) return Item.getItemFromBlock(Blocks.redstone_ore);
        if (block == Blocks.lit_redstone_lamp) return Item.getItemFromBlock(Blocks.redstone_lamp);
        if (block == Blocks.unlit_redstone_torch) return Item.getItemFromBlock(Blocks.redstone_torch);
        if (block == Blocks.redstone_wire) return Items.redstone;
        if (block == Blocks.powered_repeater || block == Blocks.unpowered_repeater) return Items.repeater;
        if (block == Blocks.powered_comparator || block == Blocks.unpowered_comparator) return Items.comparator;
        if (block == Blocks.standing_sign || block == Blocks.wall_sign) return Items.sign;
        if (block == Blocks.skull) return Items.skull;
        if (block == Blocks.bed) return Items.bed;
        if (block == Blocks.wooden_door) return Items.wooden_door;
        if (block == Blocks.iron_door) return Items.iron_door;
        if (block == Blocks.brewing_stand) return Items.brewing_stand;
        if (block == Blocks.cauldron) return Items.cauldron;
        if (block == Blocks.double_stone_slab) return Item.getItemFromBlock(Blocks.stone_slab);
        if (block == Blocks.double_wooden_slab) return Item.getItemFromBlock(Blocks.wooden_slab);
        return Item.getItemFromBlock(block);
    }
}
