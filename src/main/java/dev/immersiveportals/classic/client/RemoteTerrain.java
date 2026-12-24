package dev.immersiveportals.classic.client;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import net.minecraft.client.Minecraft;
import net.minecraft.entity.Entity;
import net.minecraft.world.IBlockAccess;
import net.minecraft.world.World;

import com.google.common.collect.Iterables;

import dev.immersiveportals.classic.client.render.PortalRemoteLod;
import dev.immersiveportals.classic.client.render.PortalTerrain;
import dev.immersiveportals.classic.config.PortalConfig;
import dev.immersiveportals.classic.net.ColumnPos;
import dev.immersiveportals.classic.net.SceneAppearance;
import dev.immersiveportals.classic.net.SceneMessage;
import dev.immersiveportals.classic.net.SceneMessage.Actor;
import dev.immersiveportals.classic.net.SceneMessage.Atmosphere;
import dev.immersiveportals.classic.net.SectionData;
import dev.immersiveportals.classic.net.TileDescriptions;
import dev.immersiveportals.classic.net.TileEventMessage.Change;
import dev.immersiveportals.classic.portal.LoadedRay;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;

public class RemoteTerrain implements PortalTerrain {

    private final Map<Integer, RemoteBlocks> worlds = new ConcurrentHashMap<>();
    private final PortalRemoteLod distant = new PortalRemoteLod();
    private Thread updateThread;
    private RemoteBlocks selected;
    private int selectedDimension;
    private long revision;
    private final Set<ColumnPos> deferredRemovals = new HashSet<>();
    private final Int2ObjectOpenHashMap<Entity> departures = new Int2ObjectOpenHashMap<>();
    private int sourceDimension;
    private int destinationDimension;

    private RemoteBlocks lookup(int dimension) {
        /*
         * Only the thread applying terrain packets may select a world for repeated section lookups.
         */
        if (Thread.currentThread() != updateThread) return worlds.get(dimension);
        if (selected == null || selectedDimension != dimension) {
            selected = worlds.get(dimension);
            selectedDimension = dimension;
        }
        return selected;
    }

    /** Prefer a client's real column, then fall back to a synchronized section of a remote scene. */
    public World loadedWorld(Minecraft client, int dimension, int x, int y, int z) {
        if (y < 0 || y > 255) return null;
        var local = client.theWorld;
        if (local != null && local.provider.dimensionId == dimension
            && !local.getChunkFromChunkCoords(x >> 4, z >> 4)
                .isEmpty())
            return local;
        var remote = lookup(dimension);
        return remote != null && LoadedRay.present(remote, x, y, z) ? remote : null;
    }

    @Override
    public PortalRemoteLod distant() {
        return distant;
    }

    @Override
    public IBlockAccess blocks(int dimension) {
        return lookup(dimension);
    }

    @Override
    public boolean hasColumn(int dimension, int x, int z) {
        var world = lookup(dimension);
        return world != null && world.hasColumn(x, z);
    }

    @Override
    public long revision(int dimension, int x, int y, int z) {
        var world = lookup(dimension);
        return world == null ? 0 : world.revision(x, y, z);
    }

    @Override
    public long meshRevision(int dimension, int x, int y, int z, long own) {
        var world = lookup(dimension);
        return world == null ? 0 : world.meshRevision(x, y, z);
    }

    @Override
    public Iterable<? extends Entity> entities(int dimension) {
        var world = lookup(dimension);
        return world == null ? List.of()
            : world.actors()
                .entities();
    }

    /*
     * The camera can look back before the first source scene arrives. Only the renderer sees these actors.
     */
    protected void depart(Minecraft client, int source, int destination) {
        departures.clear();
        sourceDimension = source;
        destinationDimension = destination;
        var world = client.theWorld;
        var player = client.thePlayer;
        var remote = lookup(source);
        int reach = (Math.min(client.gameSettings.renderDistanceChunks, PortalConfig.remoteRadius) + 1) * 16;
        for (var entity : world.getLoadedEntityList()) {
            if (entity == player || entity == player.ridingEntity
                || entity == player.riddenByEntity
                || entity.isDead
                || entity.worldObj != world
                || entity.dimension != source
                || entity.getDistanceSqToEntity(player) > reach * reach) continue;
            int id = entity.getEntityId();
            if (world.getEntityByID(id) != entity || remote != null && remote.actors()
                .entity(id) != null) continue;
            departures.put(id, entity);
            if (departures.size() == SceneMessage.LIMIT) break;
        }
    }

    @Override
    public Iterable<? extends Entity> renderEntities(int dimension) {
        var current = entities(dimension);
        if (departures.isEmpty() || dimension != sourceDimension || !PortalHandoff.showActors(destinationDimension))
            return current;
        return Iterables.concat(current, departures.values());
    }

    @Override
    public Atmosphere atmosphere(int dimension) {
        var world = lookup(dimension);
        return world == null ? null : world.atmosphere();
    }

    @Override
    public boolean hasSky(int dimension) {
        var world = lookup(dimension);
        if (world != null) return world.hasSky();
        var local = Minecraft.getMinecraft().theWorld;
        return local != null && local.provider.dimensionId == dimension ? !local.provider.hasNoSky : dimension == 0;
    }

    @Override
    public long worldTime(int dimension) {
        var world = lookup(dimension);
        if (world != null) return world.time();
        var local = Minecraft.getMinecraft().theWorld;
        return local != null && local.provider.dimensionId == dimension ? local.getWorldTime() : 6000;
    }

    @Override
    public float rainStrength(int dimension) {
        var world = lookup(dimension);
        if (world != null) return world.rain();
        var local = Minecraft.getMinecraft().theWorld;
        return local != null && local.provider.dimensionId == dimension ? local.getRainStrength(1) : 0;
    }

    public void update(ColumnPos column, int y, SectionData data) {
        update(column, y, data, TileDescriptions.EMPTY);
    }

    public void update(ColumnPos column, int y, SectionData data, byte[] tiles) {
        update(column, y, data, tiles, 0);
    }

    public void update(ColumnPos column, int y, SectionData data, byte[] tiles, int pending) {
        if (updateThread == null) updateThread = Thread.currentThread();
        var world = worlds.computeIfAbsent(column.dimension(), RemoteBlocks::new);
        long version = ++revision;
        // A fresh subscription omits empty sections. Its first packet supersedes the whole retained column,
        // even when that packet only announces air. Keep the world's current atmosphere and actors.
        if (deferredRemovals.remove(column)) world.forget(column.key(), version);
        var previous = world.sectionData(column.x(), y, column.z());
        long before = previous == null ? 0 : world.revision(column.x(), y, column.z());
        boolean refreshColumn = world.update(column.key(), y, data, version, tiles, pending);
        if (refreshColumn) {
            distant.invalidateColumn(column.dimension(), column.x(), column.z(), pending);
        } else if (before != 0 && world.sectionData(column.x(), y, column.z()) == previous) {
            if (world.revision(column.x(), y, column.z()) != before) distant.retainSurface(column, y, before, version);
        } else if (world.meshRevision(column.x(), y, column.z()) == version) {
            distant.invalidate(column.dimension(), column.x(), y, column.z());
        }
    }

    public void tileEvents(List<Change> changes) {
        long version = ++revision;
        for (var change : changes) {
            var column = change.column();
            var world = worlds.get(column.dimension());
            if (world != null && !deferredRemovals.contains(column)) world.tileEvent(change, version);
        }
    }

    public void scene(int dimension, Atmosphere sky, List<Actor> actors) {
        scene(dimension, sky, actors, Map.of());
    }

    public void scene(int dimension, Atmosphere sky, List<Actor> actors, Map<Integer, SceneAppearance> appearances) {
        var world = worlds.get(dimension);
        if (world == null && !actors.isEmpty()) world = worlds.computeIfAbsent(dimension, RemoteBlocks::new);
        if (world == null) return;
        world.scene(sky, actors, appearances);
        if (dimension == sourceDimension && !departures.isEmpty()) {
            for (var actor : actors) departures.remove(actor.id());
        }
    }

    public void crossing(int source, int previous, Actor actor) {
        crossing(source, previous, actor, null);
    }

    public void crossing(int source, int previous, Actor actor, SceneAppearance appearance) {
        if (!departures.isEmpty()) {
            if (source == sourceDimension && previous >= 0) departures.remove(previous);
            if (actor != null && actor.dimension() == sourceDimension) departures.remove(actor.id());
        }
        // A single client-thread task replaces both sides before the next render pass.
        if (previous >= 0 && (actor == null || source != actor.dimension())) {
            var old = worlds.get(source);
            if (old != null) old.actors()
                .crossing(previous, null);
            previous = -1;
        }
        if (actor != null) worlds.computeIfAbsent(actor.dimension(), RemoteBlocks::new)
            .actors()
            .crossing(previous, actor, appearance);
    }

    public void forget(ColumnPos column) {
        if (PortalHandoff.retain(column)) {
            deferredRemovals.add(column);
        } else {
            deferredRemovals.remove(column);
            remove(column);
        }
    }

    private void remove(ColumnPos column) {
        var world = worlds.get(column.dimension());
        if (world != null && world.forget(column.key(), ++revision)) {
            if (selected == world) selected = null;
            worlds.remove(column.dimension());
            world.releaseColumns();
        }
    }

    public void tick() {
        if (!departures.isEmpty() && !PortalHandoff.showActors(destinationDimension)) departures.clear();
        if (!deferredRemovals.isEmpty()) {
            deferredRemovals.removeIf(pos -> {
                if (PortalHandoff.retain(pos)) return false;
                remove(pos);
                return true;
            });
        }
        for (var world : worlds.values()) {
            world.actors()
                .tick();
            world.tickVisuals();
        }
    }

    public void clear() {
        departures.clear();
        selected = null;
        updateThread = null;
        for (var world : worlds.values()) world.releaseColumns();
        worlds.clear();
        distant.clear();
        deferredRemovals.clear();
    }
}
