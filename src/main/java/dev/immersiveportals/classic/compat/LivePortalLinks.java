package dev.immersiveportals.classic.compat;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import net.minecraft.entity.Entity;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;
import net.minecraft.world.chunk.Chunk;
import net.minecraftforge.common.DimensionManager;
import net.minecraftforge.event.world.ChunkEvent;
import net.minecraftforge.event.world.WorldEvent;

import cpw.mods.fml.common.eventhandler.SubscribeEvent;
import dev.immersiveportals.classic.ImmersivePortals;
import dev.immersiveportals.classic.api.PortalAttachment;
import dev.immersiveportals.classic.api.PortalGroup;
import dev.immersiveportals.classic.api.PortalRegistry;
import dev.immersiveportals.classic.core.geom.Shape2D;
import dev.immersiveportals.classic.core.math.Frame3D;
import dev.immersiveportals.classic.core.math.Vec3D;
import dev.immersiveportals.classic.core.portal.GroupRole;
import dev.immersiveportals.classic.core.portal.PortalEdge;
import dev.immersiveportals.classic.core.portal.PortalFlags;
import dev.immersiveportals.classic.core.portal.PortalSpec;
import dev.immersiveportals.classic.net.ColumnPos;
import dev.immersiveportals.classic.server.PortalStreaming;
import dev.immersiveportals.classic.server.SceneTickets.Column;

public class LivePortalLinks {

    private static final Map<Object, Link> ENDPOINTS = new IdentityHashMap<>();
    private static final Map<Object, Column> RETAINED = new IdentityHashMap<>();
    private static boolean resetting;
    private static final int OPEN = PortalEdge.OFF.apply(PortalFlags.DEFAULTS);
    private static final int PREVIEW = OPEN
        & ~(PortalFlags.TELEPORTABLE | PortalFlags.INTERACTABLE | PortalFlags.CROSS_COLLISION);

    public enum State {

        WARMING(PREVIEW),
        ACTIVE(OPEN),
        CLOSING(PREVIEW | PortalFlags.CLOSING);

        private final int flags;

        State(int flags) {
            this.flags = flags;
        }
    }

    public record Link(Object first, Object second, PortalRegistry.Binding binding) {

        public Object other(Object endpoint) {
            return endpoint == first ? second : endpoint == second ? first : null;
        }

        public boolean active() {
            return binding.active() && binding.group()
                .primary()
                .hasFlag(PortalFlags.TELEPORTABLE);
        }

        public void state(State state, boolean twoWay) {
            if (!binding.active()) return;
            var group = binding.group();
            if (group.primary()
                .flags() == state.flags && twoWay == group.twoWay()) return;
            binding.replace(
                new PortalGroup(
                    group.dimension(),
                    group.primary()
                        .withFlags(state.flags),
                    twoWay,
                    group.twoSided(),
                    group.attachment()));
        }

        private void detach() {
            boolean releaseFirst = ENDPOINTS.remove(first, this);
            boolean releaseSecond = ENDPOINTS.remove(second, this);
            var firstColumn = releaseFirst ? RETAINED.remove(first) : null;
            var secondColumn = releaseSecond ? RETAINED.remove(second) : null;
            try {
                binding.close();
            } finally {
                if (firstColumn != null) PortalStreaming.tickets()
                    .release(firstColumn, true);
                if (secondColumn != null) PortalStreaming.tickets()
                    .release(secondColumn, true);
            }
        }
    }

    public static Link find(Object endpoint) {
        var link = ENDPOINTS.get(endpoint);
        if (link == null || link.binding()
            .active()) return link;
        link.detach();
        return null;
    }

    /** Retain native entities that are deliberately excluded from chunk NBT. Never generate an endpoint. */
    private static void retain(Link link, Object endpoint) {
        if (ENDPOINTS.get(endpoint) != link || !(endpoint instanceof Entity entity)
            || entity.isDead
            || !entity.addedToChunk
            || !(entity.worldObj instanceof WorldServer world)) return;
        var pos = new ColumnPos(world.provider.dimensionId, entity.chunkCoordX, entity.chunkCoordZ);
        if (!world.theChunkProviderServer.chunkExists(pos.x(), pos.z())) return;
        var column = PortalStreaming.tickets()
            .acquire(pos);
        if (column == null) return;
        if (ENDPOINTS.get(endpoint) == link && column.chunk().worldObj == world) RETAINED.put(endpoint, column);
        else PortalStreaming.tickets()
            .release(column, true);
    }

    public static void remove(Object endpoint) {
        var link = ENDPOINTS.get(endpoint);
        if (link != null) link.detach();
    }

    public static Link connect(WorldServer world, Object first, Frame3D entry, WorldServer target, Object second,
        Frame3D exit, Shape2D shape, PortalAttachment attachment, State state, boolean twoWay, boolean twoSided) {
        if (resetting || first == null
            || second == null
            || first == second
            || world == target && entry.origin()
                .approxEquals(exit.origin(), 1e-4)
            || DimensionManager.getWorld(world.provider.dimensionId) != world
            || DimensionManager.getWorld(target.provider.dimensionId) != target) return null;
        var rotation = exit.reversed()
            .orientation()
            .mul(
                entry.orientation()
                    .inverse());
        PortalGroup group;
        try {
            var spec = new PortalSpec(
                UUID.randomUUID(),
                GroupRole.PRIMARY,
                entry.origin(),
                entry.orientation(),
                shape,
                Integer.toString(target.provider.dimensionId),
                exit.origin(),
                rotation,
                1,
                state.flags,
                null);
            group = new PortalGroup(world.provider.dimensionId, spec, twoWay, twoSided, attachment);
        } catch (IllegalArgumentException invalid) {
            // A native endpoint can lie outside the limits supported by a Classic group.
            ImmersivePortals.LOG.debug("Cannot project {} as an immersive portal", attachment.provider(), invalid);
            return null;
        }
        remove(first);
        remove(second);
        if (ENDPOINTS.containsKey(first) || ENDPOINTS.containsKey(second)) return null;
        var binding = PortalRegistry.get(world)
            .bind(group);
        if (!binding.active() || ENDPOINTS.containsKey(first) || ENDPOINTS.containsKey(second)) {
            binding.close();
            return null;
        }
        var link = new Link(first, second, binding);
        ENDPOINTS.put(first, link);
        ENDPOINTS.put(second, link);
        retain(link, first);
        retain(link, second);
        return binding.active() ? link : null;
    }

    @SubscribeEvent
    public void unload(ChunkEvent.Unload event) {
        unload(event.world, event.getChunk());
    }

    @SubscribeEvent
    public void unload(WorldEvent.Unload event) {
        unload(event.world, null);
    }

    private static void unload(World world, Chunk chunk) {
        if (world.isRemote || ENDPOINTS.isEmpty()) return;
        int dimension = world.provider.dimensionId;
        List<Link> expired = null;
        for (var entry : ENDPOINTS.entrySet()) {
            var link = entry.getValue();
            if (link.first() != entry.getKey()) continue;
            var group = link.binding()
                .group();
            if (group == null || !link.binding()
                .active()
                || matchesWorld(world, link.first(), dimension == group.dimension()) && contains(
                    chunk,
                    link.first(),
                    group.primary()
                        .origin())
                || matchesWorld(
                    world,
                    link.second(),
                    dimension == Integer.parseInt(
                        group.primary()
                            .targetDimension()))
                    && contains(
                        chunk,
                        link.second(),
                        group.primary()
                            .exitOrigin())) {
                if (expired == null) expired = new ArrayList<>();
                expired.add(link);
            }
        }
        if (expired != null) expired.forEach(Link::detach);
    }

    private static boolean matchesWorld(World world, Object endpoint, boolean sameDimension) {
        if (endpoint instanceof Entity entity) return entity.worldObj == world;
        if (endpoint instanceof TileEntity tile) return tile.getWorldObj() == world;
        var held = RETAINED.get(endpoint);
        if (held != null) return held.chunk().worldObj == world;
        return sameDimension;
    }

    private static boolean contains(Chunk chunk, Object endpoint, Vec3D point) {
        var held = RETAINED.get(endpoint);
        if (held != null) return chunk == null || chunk == held.chunk();
        return chunk == null || (int) Math.floor(point.x()) >> 4 == chunk.xPosition
            && (int) Math.floor(point.z()) >> 4 == chunk.zPosition;
    }

    public static void reset() {
        if (resetting) return;
        resetting = true;
        try {
            for (var link : List.copyOf(ENDPOINTS.values())) {
                if (ENDPOINTS.get(link.first()) == link) link.detach();
            }
        } finally {
            ENDPOINTS.clear();
            RETAINED.clear();
            resetting = false;
        }
    }
}
