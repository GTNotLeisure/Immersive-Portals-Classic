package dev.immersiveportals.classic.mixins.late;

import net.minecraft.item.ItemStack;

import org.spongepowered.asm.mixin.Mixin;

import dev.immersiveportals.classic.api.PortalHarvest;
import dev.immersiveportals.classic.server.PortalInteraction;
import gregtech.common.items.ItemGTToolbox;
import gregtech.common.items.toolbox.ToolboxUtil;

@Mixin(value = ItemGTToolbox.class, remap = false)
public abstract class MixinPortalGTToolbox implements PortalHarvest {

    @Override
    public boolean onPortalStartBreak(ItemStack stack, PortalHarvest.Action action) {
        var player = action.player();
        var target = action.target();
        if (player.getHeldItem() != stack || !PortalInteraction.active(player, target.world())) return false;
        var slot = ToolboxUtil.getSelectedToolType(stack)
            .orElse(null);
        if (slot == null) return false;
        var tool = ToolboxUtil.getItemInside(stack, slot)
            .orElse(null);
        if (tool == null || tool.getItem() == null || tool.getItem() instanceof ItemGTToolbox) return false;
        var before = tool.copy();
        boolean consumed = tool.getItem() instanceof PortalHarvest hook ? hook.onPortalStartBreak(tool, action)
            : target.world() == player.worldObj && tool.getItem()
                .onBlockStartBreak(tool, target.x(), target.y(), target.z(), player);
        /*
         * The toolbox returns a copy. A nested listener may replace the slot during the native harvest.
         */
        if (!ItemStack.areItemStacksEqual(tool, before) && player.getHeldItem() == stack
            && ItemStack.areItemStacksEqual(
                before,
                ToolboxUtil.getItemInside(stack, slot)
                    .orElse(null))) {
            ToolboxUtil.saveItemInside(stack, tool.stackSize > 0 ? tool : null, slot);
        }
        return consumed;
    }
}
