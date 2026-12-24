package dev.immersiveportals.classic.server;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Random;
import java.util.Set;

import net.minecraft.block.Block;
import net.minecraft.block.material.Material;
import net.minecraft.entity.Entity;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.util.MathHelper;
import net.minecraft.world.ChunkPosition;
import net.minecraft.world.Explosion;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.DimensionManager;
import net.minecraftforge.event.world.ExplosionEvent;

import cpw.mods.fml.common.eventhandler.EventPriority;
import cpw.mods.fml.common.eventhandler.SubscribeEvent;
import dev.immersiveportals.classic.ImmersivePortals;
import dev.immersiveportals.classic.api.PortalRegistry;
import dev.immersiveportals.classic.config.PortalConfig;
import dev.immersiveportals.classic.core.math.Vec3D;
import dev.immersiveportals.classic.core.portal.PortalFlags;
import dev.immersiveportals.classic.core.portal.PortalSnapshot;
import dev.immersiveportals.classic.travel.NetherPortals;
import dev.immersiveportals.classic.travel.PortalTravel;

public class PortalExplosions {

    private static final int ACCESS = PortalFlags.VISIBLE | PortalFlags.TELEPORTABLE | PortalFlags.INTERACTABLE;
    private static final double STEP = 0.3F;
    private static final List<Vec3D> DIRECTIONS = directions();

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public void detonate(ExplosionEvent.Detonate event) {
        if (!(event.world instanceof WorldServer world) || event.explosion.getClass() != Explosion.class
            || world.captureBlockSnapshots
            || world.restoringBlockSnapshots) return;
        // Vanilla applies knockback directly even when the target's attack method rejects all damage.
        event.getAffectedEntities()
            .removeIf(PortalTravel::fixed);
        var blast = event.explosion;
        // Forge posts Detonate while the native field holds the damage diameter, before restoring the power.
        double diameter = blast.explosionSize;
        if (!(diameter > 0 && diameter <= 128)) return;
        var registry = PortalRegistry.get(world);
        if (registry.groups()
            .isEmpty()) return;
        var origin = new Vec3D(blast.explosionX, blast.explosionY, blast.explosionZ);
        if (!origin.isFinite()) return;
        var heard = new HashSet<EntityPlayerMP>();
        if (PortalConfig.explosionsThroughPortals) project(event, world, registry, origin, diameter, heard);
        // An explosion in open air still has sound and particles, even if the wave hit nothing on this side.
        ImmersivePortals.instance.streaming()
            .blast(world, origin, diameter >= 4 && blast.isSmoking, heard);
    }

    public static boolean transmits(PortalSnapshot portal) {
        return portal.hasFlag(ACCESS) && !portal.hasFlag(PortalFlags.PLAYER_SPECIFIC)
            && !portal.hasFlag(PortalFlags.MIRROR)
            && !portal.hasFlag(PortalFlags.CLOSING);
    }

    private static void project(ExplosionEvent.Detonate event, WorldServer world, PortalRegistry registry, Vec3D origin,
        double diameter, Set<EntityPlayerMP> heard) {
        var faces = registry.nearby(world.provider.dimensionId, origin, diameter);
        if (faces.isEmpty()) return;
        var blast = event.explosion;
        long revision = registry.revision();
        var paths = new ArrayList<PortalBlast>();
        var closed = new ArrayList<PortalSnapshot>();
        for (var face : faces) {
            var portal = face.portal();
            if (!transmits(portal) || !portal.curved() && !portal.isInFront(origin)) continue;
            int id = Integer.parseInt(portal.targetDimension());
            var target = DimensionManager.getWorld(id);
            if (id == -1 && !world.func_73046_m()
                .getAllowNether() || target == null
                || target.captureBlockSnapshots
                || target.restoringBlockSnapshots
                || !NetherPortals.intact(face.group())) {
                closed.add(portal);
                continue;
            }
            paths.add(new PortalBlast(world, target, face, origin, blast, closed));
        }
        if (paths.isEmpty()) return;
        var blocks = event.getAffectedBlocks();
        var front = new HashSet<>(blocks);
        if (!front.isEmpty() && (blast.isSmoking || blast.isFlaming)) {
            // Use an independent stream so nearby openings never change the source world's drop rolls.
            var random = new Random(world.getTotalWorldTime() ^ origin.hashCode());
            for (var direction : DIRECTIONS) {
                double strength = diameter * .5 * (.7 + random.nextFloat() * .6);
                double distance = strength / .75;
                var hit = first(paths, origin, origin.addScaled(direction, distance));
                if (hit == null) continue;
                var entry = hit.point();
                var before = entry.addScaled(direction, -1.0e-5);
                if (!front.contains(cell(before))) continue;
                hit.path()
                    .ray(entry, direction, strength, blast);
            }
        }
        for (var path : paths) path.entities(paths);
        if (registry.revision() != revision) return;
        /*
         * A loaded gate shields the local wall even if a claim stops the projected wave.
         */
        var entities = event.getAffectedEntities();
        blocks.removeIf(cell -> {
            if (first(paths, origin, center(cell), false) == null) return false;
            front.remove(cell);
            return true;
        });
        entities.removeIf(entity -> first(paths, origin, eye(entity), false) != null);
        var used = new HashMap<WorldServer, Set<ChunkPosition>>();
        used.put(world, front);
        // The Forge list covers a box larger than the native damage sphere. Its corners may only be hit via a gate.
        Set<Entity> struck = Collections.newSetFromMap(new IdentityHashMap<>());
        for (var entity : entities) {
            if (entity.getDistance(origin.x(), origin.y(), origin.z()) <= diameter
                && eye(entity).distanceSquaredTo(origin) > 0) struck.add(entity);
        }
        for (var path : paths) path.apply(used, struck, heard, paths);
    }

    public record Hit(PortalBlast path, Vec3D point) {}

    public static Hit first(List<PortalBlast> paths, Vec3D origin, Vec3D endpoint) {
        return first(paths, origin, endpoint, true);
    }

    private static Hit first(List<PortalBlast> paths, Vec3D origin, Vec3D endpoint, boolean projecting) {
        double nearest = Double.POSITIVE_INFINITY;
        PortalBlast selected = null;
        for (var path : paths) {
            double at = path.face()
                .portal()
                .crossingFraction(origin, endpoint, 0);
            if (!Double.isFinite(at)) continue;
            if (at < nearest - 1.0e-7) {
                selected = path;
                nearest = at;
            } else if (Math.abs(at - nearest) <= 1.0e-7) selected = null;
        }
        if (selected == null || selected.obscured(endpoint, nearest)) return null;
        var entry = origin.lerp(endpoint, nearest);
        // A denied or unloaded first opening must never expose a second gate farther along the same ray.
        boolean accepted = projecting ? selected.loadedAt(entry) : selected.shields(entry);
        return accepted ? new Hit(selected, entry) : null;
    }

    public static double resistance(WorldServer world, Explosion blast, ChunkPosition cell) {
        int x = cell.chunkPosX, y = cell.chunkPosY, z = cell.chunkPosZ;
        if (!world.blockExists(x, y, z)) return Double.POSITIVE_INFINITY;
        return resistance(world, blast, cell, world.getBlock(x, y, z));
    }

    public static double resistance(WorldServer world, Explosion blast, ChunkPosition cell, Block block) {
        if (block.getMaterial() == Material.air) return 0;
        int x = cell.chunkPosX, y = cell.chunkPosY, z = cell.chunkPosZ;
        float resistance = blast.exploder == null
            ? block.getExplosionResistance(null, world, x, y, z, blast.explosionX, blast.explosionY, blast.explosionZ)
            : blast.exploder.func_145772_a(blast, world, x, y, z, block);
        return (Math.max(0, resistance) + .3) * STEP;
    }

    public static Vec3D eye(Entity entity) {
        return new Vec3D(entity.posX, entity.posY + entity.getEyeHeight(), entity.posZ);
    }

    public static Vec3D center(ChunkPosition cell) {
        return new Vec3D(cell.chunkPosX + .5, cell.chunkPosY + .5, cell.chunkPosZ + .5);
    }

    public static ChunkPosition cell(Vec3D point) {
        return new ChunkPosition(
            MathHelper.floor_double(point.x()),
            MathHelper.floor_double(point.y()),
            MathHelper.floor_double(point.z()));
    }

    private static List<Vec3D> directions() {
        var result = new ArrayList<Vec3D>();
        for (int x = -15; x <= 15; x += 2) {
            for (int y = -15; y <= 15; y += 2) {
                for (int z = -15; z <= 15; z += 2) {
                    if (Math.abs(x) == 15 || Math.abs(y) == 15 || Math.abs(z) == 15)
                        result.add(new Vec3D(x, y, z).normalized());
                }
            }
        }
        return List.copyOf(result);
    }
}
