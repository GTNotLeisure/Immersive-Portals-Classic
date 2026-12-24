package dev.immersiveportals.classic.compat;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import net.minecraft.entity.item.EntityItem;
import net.minecraft.item.ItemStack;

import appeng.entity.EntityFloatingItem;
import cpw.mods.fml.common.Optional;
import dev.immersiveportals.classic.ImmersivePortals;

public class CollectibleItems {

    private static final boolean AE = Mods.aeSupported();
    private static final Set<Class<?>> WARNED = ConcurrentHashMap.newKeySet();

    private CollectibleItems() {}

    public static ItemStack stack(EntityItem item) {
        try {
            if (AE && floating(item)) return null;
            // EntityItem.getEntityItem() fabricates a stone stack when its watcher has no payload.
            if (item.getDataWatcher()
                .getWatchableObjectItemStack(10) == null) return null;
            var stack = item.getEntityItem();
            return stack != null && stack.getItem() != null ? stack : null;
        } catch (RuntimeException | LinkageError incompatible) {
            if (WARNED.add(item.getClass())) ImmersivePortals.LOG.warn(
                "Skipping unreadable dropped item {}",
                item.getClass()
                    .getName(),
                incompatible);
            return null;
        }
    }

    @Optional.Method(modid = Mods.Id.AE2)
    private static boolean floating(EntityItem item) {
        return item instanceof EntityFloatingItem;
    }
}
