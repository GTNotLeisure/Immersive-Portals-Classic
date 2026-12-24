package dev.immersiveportals.classic.mixins.early;

import net.minecraft.client.entity.EntityClientPlayerMP;
import net.minecraft.client.entity.EntityOtherPlayerMP;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.item.ItemStack;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import dev.immersiveportals.classic.client.PortalHandoff;
import dev.immersiveportals.classic.client.PortalTravelGui.ActiveUse;
import dev.immersiveportals.classic.client.RemoteBlocks;
import dev.immersiveportals.classic.net.SceneAppearance;

@Mixin(EntityPlayer.class)
public abstract class MixinPortalItemUse implements ActiveUse, SceneAppearance.Watcher, SceneAppearance.Animator {

    @Shadow
    private ItemStack itemInUse;

    @Shadow
    private int itemInUseCount;

    @Unique
    private int ipclassic$useSlot = -1;

    @Override
    public void ipclassic$refreshAppearance() {
        ipclassic$displayUse(false);
    }

    @Override
    public void ipclassic$animateAppearance() {
        ipclassic$displayUse(true);
    }

    /**
     * Derive held-item time from slot zero and the use bit without running item callbacks.
     */
    @Unique
    private void ipclassic$displayUse(boolean advance) {
        if (!((Object) this instanceof EntityOtherPlayerMP player) || !(player.worldObj instanceof RemoteBlocks world)
            || world.actors()
                .entity(player.getEntityId()) != player)
            return;
        var held = player.isEating() && !player.isDead ? player.getHeldItem() : null;
        if (held == null || held.stackSize <= 0 || held != player.getEquipmentInSlot(0)) {
            itemInUse = null;
            itemInUseCount = 0;
        } else if (itemInUse != held) {
            int duration = held.getMaxItemUseDuration();
            if (duration <= 0) {
                itemInUse = null;
                itemInUseCount = 0;
                return;
            }
            itemInUseCount = itemInUse != null && itemInUse.getItem() == held.getItem()
                ? Math.min(duration, itemInUseCount)
                : duration;
            itemInUse = held;
        } else if (advance && itemInUseCount > 1) itemInUseCount--;
    }

    @Override
    public void ipclassic$carryUse(EntityClientPlayerMP source) {
        if (itemInUse != null || source.getItemInUseCount() <= 0
            || !source.isUsingItem()
            || source.getItemInUse() != source.getHeldItem()
            || !((Object) this instanceof EntityClientPlayerMP player)
            || source.inventory.currentItem != player.inventory.currentItem) return;
        var held = player.getHeldItem();
        if (held == null || held.stackSize <= 0 || !ItemStack.areItemStacksEqual(source.getItemInUse(), held)) return;
        ipclassic$useSlot = player.inventory.currentItem;
        itemInUse = held;
        itemInUseCount = source.getItemInUseCount();
    }

    @Override
    public void ipclassic$syncUse(ItemStack previous, ItemStack[] contents) {
        if (ipclassic$useSlot < 0) return;
        int slot = ipclassic$useSlot;
        ipclassic$useSlot = -1;
        if (previous == null || previous != itemInUse
            || itemInUseCount <= 0
            || !((Object) this instanceof EntityClientPlayerMP player)
            || slot != player.inventory.currentItem
            || !player.isEntityAlive()
            || !PortalHandoff.changingDimension()) return;
        var held = player.getHeldItem();
        if (held == previous || held == null || held.stackSize <= 0 || !ItemStack.areItemStacksEqual(held, previous))
            return;
        var target = player.inventoryContainer.getSlotFromInventory(player.inventory, slot);
        if (target != null && target.slotNumber >= 0
            && target.slotNumber < contents.length
            && ItemStack.areItemStacksEqual(held, contents[target.slotNumber])) itemInUse = held;
    }

    @Inject(method = "clearItemInUse", at = @At("HEAD"))
    private void ipclassic$endUse(CallbackInfo ci) {
        ipclassic$useSlot = -1;
    }
}
