package dev.immersiveportals.classic.travel;

import java.util.LinkedHashMap;
import java.util.Map;

import net.minecraft.entity.Entity;
import net.minecraft.entity.item.EntityEnderPearl;
import net.minecraft.world.WorldServer;
import net.minecraft.world.chunk.storage.AnvilChunkLoader;
import net.minecraftforge.common.DimensionManager;

import dev.immersiveportals.classic.ImmersivePortals;
import dev.immersiveportals.classic.api.PortalFace;
import dev.immersiveportals.classic.api.PortalGroup;
import dev.immersiveportals.classic.api.PortalRegistry;
import dev.immersiveportals.classic.api.PortalStructure.Cell;
import dev.immersiveportals.classic.config.PortalConfig;
import dev.immersiveportals.classic.core.math.Vec3D;
import dev.immersiveportals.classic.core.portal.PortalFlags;
import dev.immersiveportals.classic.core.portal.Traversal;
import dev.immersiveportals.classic.net.ColumnPos;
import dev.immersiveportals.classic.server.PortalStreaming;
import dev.immersiveportals.classic.server.SceneTickets.Column;

public class PortalApproach implements AutoCloseable {

    private static final int LOOKAHEAD = 4;
    private static final int LIFETIME = LOOKAHEAD + 2;
    private static final int MAX_PENDING = 8;
    private final Map<ColumnPos, Request> pending = new LinkedHashMap<>();
    private boolean enabled;
    private int tick;

    private static class Request {

        private final PortalGroup group;
        private final long opened;
        private final WorldServer source;
        private final WorldServer target;
        private final int started;
        private Column column;
        private boolean requested;

        private Request(PortalGroup group, WorldServer source, WorldServer target, int tick) {
            this.group = group;
            this.source = source;
            this.target = target;
            started = tick;
            opened = PortalTravel.openedAt(group);
        }

        private boolean valid(PortalRegistry registry, int tick) {
            return tick - started < LIFETIME && registry.find(group.id()) == group
                && PortalTravel.openedAt(group) == opened
                && PortalTravel.active(source)
                && PortalTravel.active(target);
        }

        private void release() {
            if (column != null) PortalStreaming.tickets()
                .release(column);
        }
    }

    public void begin(PortalRegistry registry, int now) {
        enabled = PortalConfig.seamlessTravel && PortalConfig.prepareDimensions;
        tick = now;
        if (pending.isEmpty()) return;
        var iterator = pending.values()
            .iterator();
        while (iterator.hasNext()) {
            var request = iterator.next();
            if (enabled && request.valid(registry, tick)) continue;
            iterator.remove();
            request.release();
        }
    }

    public boolean available() {
        return enabled && pending.size() < Math.min(MAX_PENDING, PortalConfig.maxChunks);
    }

    public static double lookahead(double distanceSquared) {
        if (!(distanceSquared > 1e-6)) return 0;
        return distanceSquared > 4 ? 8 / Math.sqrt(distanceSquared) : LOOKAHEAD;
    }

    public void predict(Entity entity, PortalFace face, Vec3D start, double dx, double dy, double dz, double feet) {
        var portal = face.portal();
        if (!portal.hasFlag(PortalFlags.VISIBLE) || portal.dimension()
            .equals(portal.targetDimension())
            || entity instanceof EntityEnderPearl
            || PortalTravel.launching(entity)
            || !(entity.worldObj instanceof WorldServer source)) return;
        var normal = portal.normalAt(start);
        if (dx * normal.x() + dy * normal.y() + dz * normal.z() >= -1e-6) return;
        if (!PortalProjectiles.flight(entity)) {
            var middle = start.add(0, .5 * entity.height - feet, 0);
            double reach = (Math.abs(normal.x()) + Math.abs(normal.z())) * entity.width * .5
                + Math.abs(normal.y()) * entity.height * .5;
            var edge = middle.addScaled(normal, -reach);
            if (portal.isInFront(edge)) start = edge;
        }
        var end = start.add(dx, dy, dz);
        double fraction = portal.crossingFraction(start, end, 0);
        if (!Double.isFinite(fraction)) return;
        int dimension = Integer.parseInt(portal.targetDimension());
        if (dimension == -1 && !source.func_73046_m()
            .getAllowNether()) return;
        var target = DimensionManager.getWorld(dimension);
        if (!PortalTravel.active(target)
            || !(target.theChunkProviderServer.currentChunkLoader instanceof AnvilChunkLoader)) return;
        var hit = start.lerp(end, fraction);
        var warp = portal.warp();
        var arrival = warp.applyPoint(hit)
            .add(Traversal.exitOffset(portal, hit, end, Traversal.exitClearance(portal)));
        if (!arrival.isFinite() || Math.abs(arrival.x()) >= 29999984
            || Math.abs(arrival.z()) >= 29999984
            || arrival.y() < 0
            || arrival.y() >= target.getHeight()) return;
        int cx = (int) Math.floor(arrival.x()) >> 4;
        int cz = (int) Math.floor(arrival.z()) >> 4;
        request(face.group(), source, target, cx, cz);
        double radius = Math.min(1, entity.width * .5);
        int sx = (int) Math.floor(arrival.x() - radius) >> 4;
        int sz = (int) Math.floor(arrival.z() - radius) >> 4;
        if (sx == cx) sx = (int) Math.floor(arrival.x() + radius) >> 4;
        if (sz == cz) sz = (int) Math.floor(arrival.z() + radius) >> 4;
        if (sx != cx) request(face.group(), source, target, sx, cz);
        if (sz != cz) request(face.group(), source, target, cx, sz);
        if (sx != cx && sz != cz) request(face.group(), source, target, sx, sz);
    }

    private void request(PortalGroup group, WorldServer source, WorldServer target, int cx, int cz) {
        if (!available() || Cell.loadedColumn(target, cx, cz) != null) return;
        var pos = new ColumnPos(target.provider.dimensionId, cx, cz);
        if (!pending.containsKey(pos)) pending.put(pos, new Request(group, source, target, tick));
    }

    /**
     * Share the viewer budget and only request previously saved columns in active worlds.
     */
    public void finish(PortalRegistry registry) {
        if (pending.isEmpty() || PortalConfig.loadsPerTick == 1 && (tick & 1) != 0) return;
        var tickets = PortalStreaming.tickets();
        boolean probed = false;
        var iterator = pending.entrySet()
            .iterator();
        while (iterator.hasNext()) {
            var entry = iterator.next();
            var request = entry.getValue();
            if (request.column != null || !request.valid(registry, tick)) continue;
            var pos = entry.getKey();
            var world = request.target;
            var provider = world.theChunkProviderServer;
            try {
                boolean loaded = provider.chunkExists(pos.x(), pos.z());
                if (loaded && !request.requested) {
                    iterator.remove();
                    continue;
                }
                if (!loaded) {
                    if (probed || request.requested || !tickets.canStartLoad()) continue;
                    probed = true;
                    if (!(provider.currentChunkLoader instanceof AnvilChunkLoader loader)
                        || !loader.chunkExists(world, pos.x(), pos.z())) {
                        iterator.remove();
                        continue;
                    }
                }
                if (!NetherPortals.intact(request.group)) {
                    iterator.remove();
                    continue;
                }
                request.column = tickets.acquire(pos);
                request.requested = true;
            } catch (RuntimeException | LinkageError failure) {
                iterator.remove();
                ImmersivePortals.LOG.debug("Keeping normal arrival loading at {}", pos, failure);
            }
        }
    }

    @Override
    public void close() {
        pending.values()
            .forEach(Request::release);
        pending.clear();
        enabled = false;
    }
}
