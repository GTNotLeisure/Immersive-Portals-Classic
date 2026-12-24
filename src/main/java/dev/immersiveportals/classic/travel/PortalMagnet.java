package dev.immersiveportals.classic.travel;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

import net.minecraft.entity.Entity;
import net.minecraft.entity.item.EntityXPOrb;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.inventory.IInventory;
import net.minecraft.item.ItemStack;
import net.minecraft.util.AxisAlignedBB;
import net.minecraft.world.WorldServer;

import baubles.common.lib.PlayerHandler;
import cpw.mods.fml.common.Optional;
import dev.immersiveportals.classic.compat.Mods;
import dev.immersiveportals.classic.core.math.Vec3D;

public class PortalMagnet {

    private final Map<Entity, PickupReach> routes = new IdentityHashMap<>();
    private final List<Object> merged;

    private PortalMagnet(List<?> local) {
        merged = local == null ? new ArrayList<>() : new ArrayList<>(local);
    }

    public static PortalMagnet project(EntityPlayer actor, AxisAlignedBB box, ItemStack tool, List<?> local,
        PickupReach.Selector selector, int limit, boolean nearest) {
        if (!(actor instanceof EntityPlayerMP player) || !(player.worldObj instanceof WorldServer world)
            || limit <= 0
            || PortalPickup.collecting()
            || !PortalTravel.nearOpening(world, box)) return null;
        var origin = PickupReach.bounds(player.boundingBox)
            .center();
        var paths = PickupReach.find(player, box, origin, tool, local, selector);
        if (paths.isEmpty()) return null;
        var projected = new PortalMagnet(local);
        for (var hit : paths) {
            if (PortalPickup.attempted(player, hit.entity()) || nearest && closerPlayer(hit)) continue;
            projected.routes.put(hit.entity(), hit);
            projected.merged.add(hit.entity());
            if (projected.routes.size() == limit) break;
        }
        return projected.routes.isEmpty() ? null : projected;
    }

    public static PortalMagnet project(EntityPlayer actor, Class<?> type, AxisAlignedBB box, ItemStack tool,
        List<?> local, boolean nearest) {
        return project(
            actor,
            box,
            tool,
            local,
            (world, bounds) -> world.getEntitiesWithinAABB(type, bounds),
            Integer.MAX_VALUE,
            nearest);
    }

    public static boolean carried(PickupReach hit) {
        return contains(
            hit.search()
                .player().inventory,
            hit.search()
                .tool())
            || equipped(hit);
    }

    public static boolean equipped(PickupReach hit) {
        return Mods.Baubles.isModLoaded() && worn(
            hit.search()
                .player(),
            hit.search()
                .tool());
    }

    @Optional.Method(modid = Mods.Id.BAUBLES)
    private static boolean worn(EntityPlayer player, ItemStack tool) {
        return contains(PlayerHandler.getPlayerBaubles(player), tool);
    }

    private static boolean contains(IInventory inventory, ItemStack tool) {
        if (inventory == null || tool == null || tool.stackSize <= 0) return false;
        int slots = inventory.getSizeInventory();
        for (int i = 0; i < slots; i++) if (inventory.getStackInSlot(i) == tool) return true;
        return false;
    }

    private static boolean closerPlayer(PickupReach hit) {
        var local = hit.world()
            .getClosestPlayerToEntity(hit.entity(), hit.distance());
        return local != null && local != hit.search()
            .player();
    }

    public List<?> entries() {
        return merged;
    }

    public static PickupReach route(PortalMagnet magnet, Entity entity) {
        return magnet == null ? null : magnet.routes.get(entity);
    }

    public static Vec3D target(PickupReach path, Vec3D origin) {
        return path.face()
            .portal()
            .warp()
            .applyPoint(origin);
    }

    /**
     * A relocation magnet has already applied its filters. Use native pickup in the owning world rather
     * than writing the collector's coordinates or clearing the remote entity's delay and velocity.
     */
    public static void collect(PickupReach hit) {
        collect(hit, null);
    }

    public static void collect(PickupReach hit, Predicate<PickupReach> permission) {
        if (!closerPlayer(hit)) PortalPickup.collect(hit, permission);
    }

    public void collectAll(boolean nearest) {
        collectAll(nearest, entity -> true);
    }

    public void collectAll(boolean nearest, Predicate<Entity> accepted) {
        collectAll(nearest, accepted, null);
    }

    public void collectAll(boolean nearest, Predicate<Entity> accepted, Predicate<PickupReach> permission) {
        for (var entry : merged) {
            if (!(entry instanceof Entity entity)) continue;
            var hit = routes.get(entity);
            if (hit == null || entity instanceof EntityXPOrb && entity.isInvisible() || !accepted.test(entity))
                continue;
            if (!nearest || !closerPlayer(hit)) PortalPickup.collect(hit, permission);
        }
    }

    public static void terminal(EntityPlayer player, Class<?> type, ItemStack tool, List<?> local, int x, int y, int z,
        int range, Predicate<Entity> accepted) {
        terminal(player, type, tool, local, x, y, z, range, accepted, null);
    }

    public static void terminal(EntityPlayer player, Class<?> type, ItemStack tool, List<?> local, int x, int y, int z,
        int range, Predicate<Entity> accepted, Predicate<PickupReach> permission) {
        if (!(player instanceof EntityPlayerMP) || range <= 0 || range > 40) return;
        var area = AxisAlignedBB.getBoundingBox(x - range, y - range, z - range, x + range, y + range, z + range);
        var magnet = project(player, type, area, tool, local, true);
        // The native pickup event still decides filtering, network permissions, energy and partial insertion.
        if (magnet != null) magnet.collectAll(true, accepted, permission);
    }
}
