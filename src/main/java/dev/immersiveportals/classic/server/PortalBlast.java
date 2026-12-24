package dev.immersiveportals.classic.server;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Set;
import java.util.UUID;

import net.minecraft.block.Block;
import net.minecraft.enchantment.EnchantmentProtection;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.network.play.server.S27PacketExplosion;
import net.minecraft.network.play.server.S29PacketSoundEffect;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.AxisAlignedBB;
import net.minecraft.util.DamageSource;
import net.minecraft.util.MathHelper;
import net.minecraft.util.Vec3;
import net.minecraft.world.ChunkPosition;
import net.minecraft.world.Explosion;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.DimensionManager;
import net.minecraftforge.common.util.FakePlayerFactory;
import net.minecraftforge.event.ForgeEventFactory;

import com.mojang.authlib.GameProfile;

import dev.immersiveportals.classic.api.PortalFace;
import dev.immersiveportals.classic.api.PortalRegistry;
import dev.immersiveportals.classic.api.PortalStructure.Cell;
import dev.immersiveportals.classic.compat.Protection;
import dev.immersiveportals.classic.config.PortalConfig;
import dev.immersiveportals.classic.core.math.Box3D;
import dev.immersiveportals.classic.core.math.Vec3D;
import dev.immersiveportals.classic.core.math.Warp;
import dev.immersiveportals.classic.core.portal.PortalSnapshot;
import dev.immersiveportals.classic.travel.NetherPortals;
import dev.immersiveportals.classic.travel.PortalCargo;
import dev.immersiveportals.classic.travel.PortalPickup;
import dev.immersiveportals.classic.travel.PortalTravel;

public class PortalBlast extends Explosion {

    private static final double STEP = 0.3F;
    private static final double EPSILON = 1.0e-5;
    private static final UUID AUTOMATION = UUID.fromString("a44b55d9-84d5-4320-abbb-be200a969ebe");

    private record Sample(WorldServer world, ChunkPosition position, Block block, int metadata, TileEntity tile) {

        private boolean unchanged() {
            int x = position.chunkPosX, y = position.chunkPosY, z = position.chunkPosZ;
            var cell = new Cell(world, x, y, z);
            return cell.loaded() && world.getBlock(x, y, z) == block
                && world.getBlockMetadata(x, y, z) == metadata
                && (tile == null || cell.tile() == tile);
        }
    }

    private static class TerrainRay {

        private final List<Sample> samples = new ArrayList<>();
        private int unchanged = -1;

        private Sample observe(WorldServer world, ChunkPosition position, boolean loaded) {
            if (!samples.isEmpty()) {
                var previous = samples.get(samples.size() - 1);
                if (previous.world() == world && previous.position()
                    .equals(position)) return previous;
            }
            int x = position.chunkPosX, y = position.chunkPosY, z = position.chunkPosZ;
            var cell = new Cell(world, x, y, z);
            if (!loaded && !cell.loaded()) return null;
            var block = world.getBlock(x, y, z);
            int metadata = world.getBlockMetadata(x, y, z);
            boolean hasTile = block.hasTileEntity(metadata);
            var tile = hasTile ? cell.tile() : null;
            if (hasTile && tile == null) return null;
            var sample = new Sample(world, position, block, metadata, tile);
            samples.add(sample);
            return sample;
        }

        private boolean permits(int count) {
            /*
             * Native callbacks can replace a later target after the initial path check.
             */
            if (unchanged >= 0) return count <= unchanged && samples.get(count - 1)
                .unchanged();
            unchanged = 0;
            for (var sample : samples) {
                if (!sample.unchanged()) break;
                unchanged++;
            }
            return count <= unchanged;
        }
    }

    private record State(TerrainRay path, int count) {

        private boolean current() {
            return path.samples.get(count - 1)
                .unchanged();
        }
    }

    private record Impact(Entity entity, UUID uuid, int id, Vec3D position, Vec3D direction, double force) {

        private boolean current(WorldServer world) {
            return !entity.isDead && entity.worldObj == world
                && entity.dimension == world.provider.dimensionId
                && entity.boundingBox != null
                && id == entity.getEntityId()
                && uuid.equals(entity.getUniqueID())
                && world.getEntityByID(id) == entity
                && position.approxEquals(new Vec3D(entity.posX, entity.posY, entity.posZ), EPSILON);
        }
    }

    private final WorldServer source;
    private final WorldServer target;
    private final PortalFace face;
    private final Vec3D origin;
    private final Vec3D virtual;
    private final Warp inverse;
    private final List<PortalSnapshot> closed;
    private final List<PortalSnapshot> barriers = new ArrayList<>();
    private final PortalRegistry registry;
    private final long revision;
    private final double diameter;
    private final double mappedRadius;
    private final Entity originalExploder;
    private final EntityLivingBase placer;
    private final boolean allowSmoke;
    private final boolean allowFire;
    private final Map<ChunkPosition, State> blocks = new LinkedHashMap<>();
    private final Map<Entity, Impact> impacts = new LinkedHashMap<>();
    private final Map<Long, Boolean> access = new HashMap<>();
    private final Map<Long, Boolean> entrances = new HashMap<>();
    private Set<EntityPlayerMP> listeners;
    private EntityPlayerMP blastActor;

    public PortalBlast(WorldServer source, WorldServer target, PortalFace face, Vec3D origin, Explosion original) {
        this(source, target, face, origin, original, List.of());
    }

    public PortalBlast(WorldServer source, WorldServer target, PortalFace face, Vec3D origin, Explosion original,
        List<PortalSnapshot> closed) {
        this(
            source,
            target,
            face,
            origin,
            original,
            face.portal()
                .warp()
                .applyPoint(origin),
            closed);
    }

    private PortalBlast(WorldServer source, WorldServer target, PortalFace face, Vec3D origin, Explosion original,
        Vec3D virtual, List<PortalSnapshot> closed) {
        super(target, original.exploder, virtual.x(), virtual.y(), virtual.z(), original.explosionSize * .5F);
        this.source = source;
        this.target = target;
        this.face = face;
        this.origin = origin;
        this.virtual = virtual;
        this.inverse = face.portal()
            .warp()
            .inverse();
        this.closed = closed;
        diameter = original.explosionSize;
        mappedRadius = diameter * Math.max(
            1,
            face.portal()
                .warp()
                .scale());
        registry = PortalRegistry.get(source);
        revision = registry.revision();
        var bounds = face.portal()
            .exitBounds();
        for (var next : registry.nearby(
            target.provider.dimensionId,
            bounds.center(),
            bounds.halfExtents()
                .length() + diameter)) {
            if (PortalExplosions.transmits(next.portal())) barriers.add(next.portal());
        }
        originalExploder = original.exploder;
        placer = original.getExplosivePlacedBy();
        allowSmoke = isSmoking = original.isSmoking;
        allowFire = isFlaming = original.isFlaming;
    }

    public PortalFace face() {
        return face;
    }

    public boolean obscured(Vec3D endpoint, double nearest) {
        for (var gate : closed) {
            if (gate.crossingFraction(origin, endpoint, 0) <= nearest + 1e-7) return true;
        }
        return false;
    }

    public boolean loadedAt(Vec3D entry) {
        return reaches(entry, true);
    }

    public boolean shields(Vec3D entry) {
        return reaches(entry, false);
    }

    private boolean reaches(Vec3D entry, boolean projecting) {
        var portal = face.portal();
        var normal = portal.normalAt(entry);
        var before = PortalExplosions.cell(entry.addScaled(normal, EPSILON));
        if (!new Cell(source, before.chunkPosX, before.chunkPosY, before.chunkPosZ).loaded()
            || projecting && !accessible(source, before.chunkPosX, before.chunkPosZ, entrances)) return false;
        var exit = portal.warp()
            .applyPoint(entry)
            .addScaled(
                portal.warp()
                    .applyDirection(normal),
                -EPSILON);
        var after = PortalExplosions.cell(exit);
        return new Cell(target, after.chunkPosX, after.chunkPosY, after.chunkPosZ).loaded()
            && (!projecting || accessible(target, after.chunkPosX, after.chunkPosZ, access));
    }

    private double barrierDistance(Vec3D exit, Vec3D direction, double length) {
        if (barriers.isEmpty() || length <= EPSILON) return Double.POSITIVE_INFINITY;
        var start = exit.addScaled(direction, EPSILON);
        var end = exit.addScaled(direction, length);
        double nearest = Double.POSITIVE_INFINITY;
        for (var gate : barriers) {
            double fraction = gate.crossingFraction(start, end, 0);
            if (fraction < nearest) nearest = fraction;
        }
        return EPSILON + nearest * (length - EPSILON);
    }

    private boolean intact() {
        return PortalConfig.explosionsThroughPortals && DimensionManager.getWorld(source.provider.dimensionId) == source
            && !source.captureBlockSnapshots
            && !source.restoringBlockSnapshots
            && DimensionManager.getWorld(target.provider.dimensionId) == target
            && (target.provider.dimensionId != -1 || source.func_73046_m()
                .getAllowNether())
            && !target.captureBlockSnapshots
            && !target.restoringBlockSnapshots
            && PortalRegistry.get(source) == registry
            && registry.revision() == revision
            && registry.find(
                face.group()
                    .id())
                == face.group()
            && explosionX == virtual.x()
            && explosionY == virtual.y()
            && explosionZ == virtual.z()
            && exploder == originalExploder
            && getExplosivePlacedBy() == placer
            && (!isSmoking || allowSmoke)
            && (!isFlaming || allowFire)
            && NetherPortals.intact(face.group());
    }

    private boolean allowed(int x, int y, int z) {
        return new Cell(target, x, y, z).loaded() && accessible(target, x, z, access);
    }

    private boolean accessible(WorldServer world, int x, int z, Map<Long, Boolean> cache) {
        long key = ((long) (x >> 4) << 32) ^ ((z >> 4) & 0xffffffffL);
        return cache.computeIfAbsent(key, ignored -> permitted(world, x, z));
    }

    private boolean permitted(WorldServer world, int x, int z) {
        return Protection.allowFrame(world, x, z) && Protection
            .allowLink(source, MathHelper.floor_double(origin.x()), MathHelper.floor_double(origin.z()), world, x, z);
    }

    private boolean stillAccessible(WorldServer world, Map<Long, Boolean> cache) {
        for (var entry : cache.entrySet()) {
            long key = entry.getKey();
            int x = (int) (key >> 32), z = (int) key;
            if (entry.getValue() && (Cell.loadedColumn(world, x, z) == null || !permitted(world, x << 4, z << 4)))
                return false;
        }
        return true;
    }

    private boolean mayHit(Entity entity) {
        if (PortalCargo.reserved(entity) || PortalPickup.reserved(entity) || PortalTravel.fixed(entity)) return false;
        if (!(placer instanceof EntityPlayer player)) return true;
        if (entity instanceof EntityPlayer victim && !victim.canAttackPlayer(player)) return false;
        return !(player instanceof EntityPlayerMP actor) || Protection.allowEntity(actor, entity);
    }

    public void ray(Vec3D entry, Vec3D direction, double strength) {
        ray(entry, direction, strength, null);
    }

    /** A null source explosion means the caller has already accounted for the incoming path's losses. */
    public void ray(Vec3D entry, Vec3D direction, double strength, Explosion incoming) {
        var path = new TerrainRay();
        double travel = origin.distanceTo(entry);
        for (double d = 0; d < travel; d += STEP) {
            var sample = path.observe(source, PortalExplosions.cell(origin.addScaled(direction, d)), false);
            if (sample == null) return;
            if (incoming != null) {
                strength -= STEP * .75
                    + PortalExplosions.resistance(source, incoming, sample.position(), sample.block());
                if (!(strength > 0)) return;
            }
        }
        var warp = face.portal()
            .warp();
        var exit = warp.applyPoint(entry);
        var outgoing = warp.applyDirection(direction);
        double end = barrierDistance(exit, outgoing, strength / .75 + STEP);
        for (double d = EPSILON; strength > 0 && d < end; d += STEP, strength -= STEP * .75) {
            var cell = PortalExplosions.cell(exit.addScaled(outgoing, d));
            int x = cell.chunkPosX, y = cell.chunkPosY, z = cell.chunkPosZ;
            if (!allowed(x, y, z)) return;
            var sample = path.observe(target, cell, true);
            if (sample == null) return;
            var block = sample.block();
            strength -= PortalExplosions.resistance(target, this, cell, block);
            if (!(strength > 0)) return;
            if (block == Blocks.air && !isFlaming || block == NetherPortals.light()) continue;
            if (exploder != null && !exploder.func_145774_a(this, target, x, y, z, block, (float) strength)) continue;
            if (blocks.containsKey(cell)) continue;
            blocks.put(cell, new State(path, path.samples.size()));
        }
    }

    public void entities(List<PortalBlast> paths) {
        // The mapped source leg is scaled, while actual blast distance charges each leg in world units.
        var box = face.portal()
            .exitBounds()
            .inflate(diameter)
            .intersection(Box3D.around(virtual, mappedRadius, mappedRadius, mappedRadius));
        if (box == null) return;
        var bounds = AxisAlignedBB
            .getBoundingBox(box.minX(), box.minY(), box.minZ(), box.maxX(), box.maxY(), box.maxZ());
        for (Object value : target.getEntitiesWithinAABBExcludingEntity(exploder, bounds)) {
            if (!(value instanceof Entity entity) || entity.isDead
                || entity.worldObj != target
                || entity.boundingBox == null
                || !withinReach(entity.boundingBox)) continue;
            var position = new Vec3D(entity.posX, entity.posY, entity.posZ);
            var cell = PortalExplosions.cell(position);
            if (!allowed(cell.chunkPosX, cell.chunkPosY, cell.chunkPosZ) || !mayHit(entity)) continue;
            var direction = PortalExplosions.eye(entity)
                .sub(virtual);
            if (direction.lengthSquared() < EPSILON * EPSILON) continue;
            double force = exposure(paths, entity.boundingBox);
            if (force > 0) impacts.put(
                entity,
                new Impact(
                    entity,
                    entity.getUniqueID(),
                    entity.getEntityId(),
                    position,
                    direction.normalized(),
                    force));
        }
    }

    private boolean withinReach(AxisAlignedBB box) {
        double x = Math.max(0, Math.max(box.minX - virtual.x(), virtual.x() - box.maxX));
        double y = Math.max(0, Math.max(box.minY - virtual.y(), virtual.y() - box.maxY));
        double z = Math.max(0, Math.max(box.minZ - virtual.z(), virtual.z() - box.maxZ));
        return x * x + y * y + z * z < mappedRadius * mappedRadius;
    }

    private double exposure(List<PortalBlast> paths, AxisAlignedBB box) {
        double squared = mappedRadius * mappedRadius;
        int nx = samples(box.maxX - box.minX), ny = samples(box.maxY - box.minY), nz = samples(box.maxZ - box.minZ);
        double total = 0;
        for (int ix = 0; ix < nx; ix++) {
            for (int iy = 0; iy < ny; iy++) {
                for (int iz = 0; iz < nz; iz++) {
                    var p = new Vec3D(
                        box.minX + (box.maxX - box.minX) * ix / (nx - 1),
                        box.minY + (box.maxY - box.minY) * iy / (ny - 1),
                        box.minZ + (box.maxZ - box.minZ) * iz / (nz - 1));
                    if (!(p.distanceSquaredTo(virtual) < squared)) continue;
                    var hit = PortalExplosions.first(paths, origin, inverse.applyPoint(p));
                    if (hit == null || hit.path() != this) continue;
                    var entry = hit.point();
                    var exit = face.portal()
                        .warp()
                        .applyPoint(entry);
                    double travel = exit.distanceTo(p);
                    double distance = origin.distanceTo(entry) + travel;
                    if (!(distance < diameter)) continue;
                    if (!barriers.isEmpty() && travel > EPSILON
                        && Double.isFinite(
                            barrierDistance(
                                exit,
                                p.sub(exit)
                                    .mul(1 / travel),
                                travel)))
                        continue;
                    if (!visible(source, origin, entry) || !visible(target, p, exit)) continue;
                    total += 1 - distance / diameter;
                }
            }
        }
        return total / (nx * ny * nz);
    }

    private static int samples(double length) {
        return Math.max(2, Math.min(8, (int) (length * 2) + 2));
    }

    private static boolean visible(WorldServer world, Vec3D from, Vec3D end) {
        double length = from.distanceTo(end);
        var last = length <= EPSILON ? from : end.lerp(from, EPSILON / length);
        return LoadedSight.clear(world, from, last, 128);
    }

    private static Vec3 vector(Vec3D point) {
        return Vec3.createVectorHelper(point.x(), point.y(), point.z());
    }

    public void apply(Map<WorldServer, Set<ChunkPosition>> used, Set<Entity> struck, Set<EntityPlayerMP> heard) {
        apply(used, struck, heard, List.of(this));
    }

    public void apply(Map<WorldServer, Set<ChunkPosition>> used, Set<Entity> struck, Set<EntityPlayerMP> heard,
        List<PortalBlast> paths) {
        var prior = used.computeIfAbsent(target, ignored -> new HashSet<>());
        blocks.keySet()
            .removeAll(prior);
        impacts.keySet()
            .removeIf(struck::contains);
        if (blocks.isEmpty() && impacts.isEmpty() || !intact()) return;
        float power = explosionSize;
        if (ForgeEventFactory.onExplosionStart(target, this) || !intact() || explosionSize != power) return;
        affectedBlockPositions.addAll(blocks.keySet());
        var entities = new ArrayList<>(impacts.keySet());
        explosionSize *= 2;
        try {
            ForgeEventFactory.onExplosionDetonate(target, this, entities, diameter);
            if (explosionSize != diameter) return;
        } finally {
            explosionSize = power;
        }
        if (!intact() || !stillAccessible(source, entrances) || !stillAccessible(target, access)) return;
        access.clear();
        entrances.clear();
        func_77277_b().clear();
        boolean applied = false;
        for (var entity : entities) {
            var impact = impacts.get(entity);
            if (impact == null || impact.entity() != entity
                || struck.contains(entity)
                || !impact.current(target)
                || !mayHit(entity)) continue;
            if (!intact()) return;
            var cell = PortalExplosions.cell(impact.position());
            if (!allowed(cell.chunkPosX, cell.chunkPosY, cell.chunkPosZ)) continue;
            // A Forge callback can move a shield into the path. Removing one cannot amplify an observed impact.
            double force = Math.min(impact.force(), exposure(paths, entity.boundingBox));
            if (!(force > 0) || !impact.current(target) || !struck.add(entity)) continue;
            if (!PortalDamage.attack(
                entity,
                DamageSource.setExplosionSource(this),
                (int) ((force * force + force) * 4 * diameter + 1))) continue;
            applied = true;
            if (!impact.current(target) || !mayHit(entity) || !permitted(target, cell.chunkPosX, cell.chunkPosZ))
                continue;
            if (!intact()) return;
            var delta = impact.direction()
                .mul(EnchantmentProtection.func_92092_a(entity, force));
            entity.motionX += delta.x();
            entity.motionY += delta.y();
            entity.motionZ += delta.z();
            if (entity instanceof EntityPlayerMP player) func_77277_b().put(
                player,
                vector(
                    impact.direction()
                        .mul(force)));
        }
        if (!intact() || !stillAccessible(source, entrances) || !stillAccessible(target, access)) return;
        access.clear();
        var actor = placer instanceof EntityPlayerMP player ? player : automation(target);
        if (!affectedBlockPositions.isEmpty()) {
            affectedBlockPositions.removeIf(cell -> !unchanged(cell, actor) || !prior.add(cell));
        }
        if (affectedBlockPositions.isEmpty() && !applied) return;
        listeners = heard;
        blastActor = actor;
        try {
            doExplosionB(false);
        } finally {
            listeners = null;
            blastActor = null;
        }
        if (!isSmoking) affectedBlockPositions.clear();
        List<ChunkPosition> display = null;
        for (Object viewer : target.playerEntities) {
            if (!(viewer instanceof EntityPlayerMP player) || player.worldObj != target || player.isDead) continue;
            var push = func_77277_b().get(player);
            // Some packs replace the native sound invocation entirely. Their own sound handling still takes precedence.
            if (player.getDistanceSq(explosionX, explosionY, explosionZ) < 4096) heard.add(player);
            else if (push == null) continue;
            if (display == null) {
                display = displayCells(explosionX, explosionY, explosionZ, affectedBlockPositions);
                /**
                 * S27 removes every listed client block, even if a callback replaced it during the detonation.
                 */
                display.removeIf(cell -> !removed(cell));
            }
            player.playerNetServerHandler.sendPacket(
                new S27PacketExplosion(
                    (float) explosionX,
                    (float) explosionY,
                    (float) explosionZ,
                    explosionSize,
                    display,
                    push));
        }
    }

    private boolean removed(ChunkPosition cell) {
        int x = cell.chunkPosX, y = cell.chunkPosY, z = cell.chunkPosZ;
        return new Cell(target, x, y, z).loaded() && target.getBlock(x, y, z) == Blocks.air;
    }

    /**
     * One S29 per listener for the entire blast, with priority given to the original center.
     */
    public boolean sendSound(World world, double x, double y, double z, String sound, float volume, float pitch) {
        if (listeners == null || world != target
            || !"random.explode".equals(sound)
            || x != explosionX
            || y != explosionY
            || z != explosionZ) return false;
        double radius = 16 * Math.max(1, volume);
        var packet = new S29PacketSoundEffect(sound, x, y, z, volume, pitch);
        for (Object viewer : target.playerEntities) {
            if (!(viewer instanceof EntityPlayerMP player) || player.worldObj != target
                || player.getDistanceSq(x, y, z) >= radius * radius) continue;
            // The original doExplosionB runs after the Forge detonation callback, including on same-world routes.
            if (source == target && player.getDistanceSq(origin.x(), origin.y(), origin.z()) < 4096) continue;
            if (listeners.add(player)) player.playerNetServerHandler.sendPacket(packet);
        }
        return true;
    }

    private static List<ChunkPosition> displayCells(double x, double y, double z, List<ChunkPosition> cells) {
        // S27 encodes a float center and signed byte offsets. Ordinary block updates deliver out-of-range cells.
        int cx = (int) (float) x, cy = (int) (float) y, cz = (int) (float) z;
        var result = new ArrayList<ChunkPosition>(cells.size());
        for (var cell : cells) {
            int dx = cell.chunkPosX - cx, dy = cell.chunkPosY - cy, dz = cell.chunkPosZ - cz;
            if (dx == (byte) dx && dy == (byte) dy && dz == (byte) dz) result.add(cell);
        }
        return result;
    }

    private static EntityPlayerMP automation(WorldServer world) {
        // Forge 1.7.10 caches FakePlayers by profile across all dimensions.
        var id = new UUID(
            AUTOMATION.getMostSignificantBits(),
            AUTOMATION.getLeastSignificantBits() ^ Integer.toUnsignedLong(world.provider.dimensionId));
        return FakePlayerFactory.get(world, new GameProfile(id, "[PortalBlast]"));
    }

    public Iterator<ChunkPosition> terrain(boolean ignition) {
        if (!intact() || (ignition ? !isFlaming : !isSmoking) || affectedBlockPositions.isEmpty()) {
            return Collections.emptyIterator();
        }
        var snapshot = List.copyOf(affectedBlockPositions);
        return new Iterator<>() {

            private int index;
            private ChunkPosition next;

            @Override
            public boolean hasNext() {
                if (next != null) return true;
                while (index < snapshot.size()) {
                    if (!intact()) {
                        index = snapshot.size();
                        return false;
                    }
                    var candidate = snapshot.get(index++);
                    if (ignition ? canIgniteCell(candidate) : unchanged(candidate, blastActor)) {
                        next = candidate;
                        return true;
                    }
                }
                return false;
            }

            @Override
            public ChunkPosition next() {
                if (!hasNext()) throw new NoSuchElementException();
                var result = next;
                next = null;
                return result;
            }
        };
    }

    public boolean dropping(World world, int x, int y, int z, Block block, int metadata) {
        return world == target && current(x, y, z, block) && world.getBlockMetadata(x, y, z) == metadata;
    }

    public void destroy(World world, int x, int y, int z, Block block, Runnable original) {
        if (world == target && current(x, y, z, block)) original.run();
    }

    private boolean current(int x, int y, int z, Block block) {
        var state = blocks.get(new ChunkPosition(x, y, z));
        return state != null && block != NetherPortals.light()
            && intact()
            && allowed(x, y, z)
            && state.current()
            && target.getBlock(x, y, z) == block;
    }

    public boolean mayIgnite(World world, int x, int y, int z, Block block) {
        return world == target && isFlaming
            && block == Blocks.fire
            && canIgniteCell(new ChunkPosition(x, y, z))
            && intact()
            && PortalSignals.ready(target, x, y, z)
            && target.getBlock(x, y, z) == Blocks.air;
    }

    private boolean canIgniteCell(ChunkPosition cell) {
        int x = cell.chunkPosX, y = cell.chunkPosY, z = cell.chunkPosZ;
        return blocks.containsKey(cell) && allowed(x, y, z)
            && (blastActor == null || !target.func_73046_m()
                .isBlockProtected(target, x, y, z, blastActor));
    }

    private boolean unchanged(ChunkPosition cell, EntityPlayerMP actor) {
        var state = blocks.get(cell);
        if (state == null) return false;
        int x = cell.chunkPosX, y = cell.chunkPosY, z = cell.chunkPosZ;
        return allowed(x, y, z) && !target.func_73046_m()
            .isBlockProtected(target, x, y, z, actor)
            && target.checkChunksExist(x - 1, y, z - 1, x + 1, y, z + 1)
            && state.path()
                .permits(state.count());
    }
}
