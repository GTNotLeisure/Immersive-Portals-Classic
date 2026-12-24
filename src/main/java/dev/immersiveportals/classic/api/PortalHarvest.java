package dev.immersiveportals.classic.api;

import java.util.function.Predicate;

import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.item.ItemStack;
import net.minecraft.util.MovingObjectPosition;

import dev.immersiveportals.classic.api.PortalStructure.Cell;

@FunctionalInterface
public interface PortalHarvest {

    /**
     * Return true to consume an authorized portal break before ordinary harvest and durability callbacks.
     */
    boolean onPortalStartBreak(ItemStack stack, Action action);

    interface Action {

        EntityPlayerMP player();

        Cell target();

        MovingObjectPosition hit();

        int side();

        float yaw();

        boolean additional();

        boolean current();

        boolean harvest(int x, int y, int z, Predicate<Cell> eligible);

        /**
         * Complete this block using Forge harvesting inside a tool's scoped drop collector.
         */
        boolean harvestTarget();

        /**
         * Continue a consumed primary break on the next tick while the player, tool and path remain valid.
         */
        boolean defer(PortalHarvest continuation);
    }
}
