package dev.immersiveportals.classic.api;

import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.init.Items;
import net.minecraft.item.EnumAction;
import net.minecraft.item.Item;
import net.minecraft.item.ItemBucket;
import net.minecraft.item.ItemEgg;
import net.minecraft.item.ItemEnderPearl;
import net.minecraft.item.ItemExpBottle;
import net.minecraft.item.ItemFishingRod;
import net.minecraft.item.ItemGlassBottle;
import net.minecraft.item.ItemLilyPad;
import net.minecraft.item.ItemPotion;
import net.minecraft.item.ItemSnowball;
import net.minecraft.item.ItemStack;
import net.minecraftforge.fluids.FluidContainerRegistry;
import net.minecraftforge.fluids.IFluidContainerItem;

import dev.immersiveportals.classic.ImmersivePortals;

public class PortalItemUse {

    public enum Mode {

        DEFAULT,
        PLAYER,
        BLOCK,
        FLUID,
        COLLECT,
        PLACE,
        DISABLED;

        public boolean liquids() {
            return this == FLUID || this == COLLECT;
        }
    }

    @FunctionalInterface
    public interface Provider {

        Mode mode(EntityPlayer player, ItemStack stack);
    }

    private static volatile Map<Item, Provider> items = Map.of();
    private static volatile Map<Item, PortalHarvest> harvests = Map.of();
    private static final Set<Class<?>> WARNED = ConcurrentHashMap.newKeySet();

    private PortalItemUse() {}

    public static synchronized void register(Item item, Provider provider) {
        var copy = new IdentityHashMap<>(items);
        copy.put(Objects.requireNonNull(item), Objects.requireNonNull(provider));
        items = copy;
    }

    public static synchronized void registerHarvest(Item item, PortalHarvest handler) {
        var copy = new IdentityHashMap<>(harvests);
        copy.put(Objects.requireNonNull(item), Objects.requireNonNull(handler));
        harvests = copy;
    }

    public static PortalHarvest harvest(Item item) {
        if (item == null) return null;
        var registered = harvests.get(item);
        if (registered != null) return registered;
        return item instanceof PortalHarvest nativeHook ? nativeHook : null;
    }

    public static Mode resolve(EntityPlayer player, ItemStack stack) {
        return resolve(player, stack, false);
    }

    public static boolean picksLiquid(EntityPlayer player, ItemStack stack) {
        return resolve(player, stack, true).liquids();
    }

    private static Mode resolve(EntityPlayer player, ItemStack stack, boolean tracing) {
        if (stack == null || stack.getItem() == null) return Mode.DEFAULT;
        var item = stack.getItem();
        var provider = items.get(item);
        if (provider == null && item instanceof Provider direct) provider = direct;
        try {
            if (provider != null) {
                var mode = Objects.requireNonNull(provider.mode(player, stack), "Missing item use mode");
                if (mode != Mode.DEFAULT) return mode;
            }
            if (item == Items.bucket || item instanceof ItemGlassBottle) return Mode.COLLECT;
            if (item instanceof ItemBucket)
                return FluidContainerRegistry.isEmptyContainer(stack) ? Mode.COLLECT : Mode.PLACE;
            if (item instanceof ItemLilyPad) return Mode.FLUID;
            if (tracing && !(item instanceof IFluidContainerItem)) return Mode.DEFAULT;
            /*
             * Some tools report blocking as their use action and handle the target in a block callback.
             */
            var action = stack.getItemUseAction();
            if (action == EnumAction.eat || action == EnumAction.drink
                || action == EnumAction.bow
                || item instanceof ItemPotion
                || item instanceof ItemSnowball
                || item instanceof ItemEgg
                || item instanceof ItemEnderPearl
                || item instanceof ItemExpBottle
                || item instanceof ItemFishingRod) return Mode.PLAYER;
            if (item instanceof IFluidContainerItem container && container.getCapacity(stack) > 0) return Mode.FLUID;
            return Mode.DEFAULT;
        } catch (RuntimeException | LinkageError failure) {
            var type = provider == null ? item.getClass() : provider.getClass();
            if (WARNED.add(type))
                ImmersivePortals.LOG.warn("Unable to resolve portal use for {}", type.getName(), failure);
            return Mode.DISABLED;
        }
    }
}
