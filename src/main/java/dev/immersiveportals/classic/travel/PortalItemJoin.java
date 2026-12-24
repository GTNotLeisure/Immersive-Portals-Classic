package dev.immersiveportals.classic.travel;

import java.util.Map;
import java.util.function.BooleanSupplier;

import net.minecraft.entity.Entity;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.item.ItemStack;
import net.minecraft.world.WorldServer;

import dev.immersiveportals.classic.compat.CollectibleItems;

public class PortalItemJoin {

    private static final ThreadLocal<PortalItemJoin> ACTIVE = new ThreadLocal<>();
    private final EntityItem staged;
    private final PortalMotion arrival;
    private EntityItem replacement;
    private boolean replacing;
    private boolean joined;

    private PortalItemJoin(EntityItem staged, PortalMotion arrival) {
        this.staged = staged;
        this.arrival = arrival;
    }

    /**
     * Forge may cancel the plain item join and recursively spawn a custom item for its current stack.
     */
    public static boolean spawn(WorldServer world, Entity source, Entity copy, PortalMotion arrival,
        Map<Entity, Entity> copies) {
        if (copy.getClass() != EntityItem.class) return PortalRelations.spawn(world, copy);
        var previous = ACTIVE.get();
        var attempt = new PortalItemJoin((EntityItem) copy, arrival);
        ACTIVE.set(attempt);
        try {
            boolean spawned = PortalRelations.spawn(world, copy);
            if (!attempt.replacing) return spawned;
            if (spawned || !attempt.joined || !copy.isDead || attempt.replacement.isDead) return false;
            copies.put(source, attempt.replacement);
            attempt.replacement = null;
            return true;
        } finally {
            if (previous == null) ACTIVE.remove();
            else ACTIVE.set(previous);
            if (attempt.replacement != null) PortalRelations.retire(attempt.replacement);
        }
    }

    /**
     * Keep the native factory and both cancellable event chains. Only a fresh, independent item may replace the copy.
     */
    public static boolean replace(Entity original, Entity generated, BooleanSupplier join) {
        var attempt = ACTIVE.get();
        if (attempt == null || attempt.staged != original) return join.getAsBoolean();
        if (attempt.replacing) return false;
        attempt.replacing = true;
        if (!(generated instanceof EntityItem item) || item.getClass() == EntityItem.class
            || item.worldObj != original.worldObj
            || item.addedToChunk
            || item.isDead
            || item.worldObj.getEntityByID(item.getEntityId()) != null
            || item.ridingEntity != null
            || item.riddenByEntity != null
            || original.ridingEntity != null
            || original.riddenByEntity != null) return false;
        attempt.replacement = item;
        PortalPickup.stage(item);
        var payload = CollectibleItems.stack(attempt.staged);
        if (payload == null || !ItemStack.areItemStacksEqual(payload, CollectibleItems.stack(item))
            || !PortalCargo.copyItem(attempt.staged, item)
            || item.isDead
            || !original.getUniqueID()
                .equals(item.getUniqueID()))
            return false;
        attempt.arrival.apply(item);
        boolean force = item.forceSpawn;
        item.forceSpawn = false;
        try {
            attempt.joined = join.getAsBoolean();
            return attempt.joined;
        } finally {
            item.forceSpawn = force;
        }
    }
}
