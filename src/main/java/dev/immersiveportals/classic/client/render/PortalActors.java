package dev.immersiveportals.classic.client.render;

import java.nio.FloatBuffer;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import net.minecraft.block.Block;
import net.minecraft.client.Minecraft;
import net.minecraft.client.entity.EntityClientPlayerMP;
import net.minecraft.client.multiplayer.ChunkProviderClient;
import net.minecraft.client.renderer.OpenGlHelper;
import net.minecraft.client.renderer.RenderHelper;
import net.minecraft.client.renderer.Tessellator;
import net.minecraft.client.renderer.entity.RenderManager;
import net.minecraft.client.renderer.tileentity.TileEntityRendererDispatcher;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityLiving;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.effect.EntityLightningBolt;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.tileentity.TileEntityChest;
import net.minecraft.util.AxisAlignedBB;
import net.minecraft.world.EnumSkyBlock;
import net.minecraft.world.IBlockAccess;
import net.minecraft.world.World;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.IChunkProvider;
import net.minecraftforge.client.ForgeHooksClient;
import net.minecraftforge.client.MinecraftForgeClient;

import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;

import dev.immersiveportals.classic.ImmersivePortals;
import dev.immersiveportals.classic.client.ActorMotion;
import dev.immersiveportals.classic.client.PortalHandoff;
import dev.immersiveportals.classic.client.PortalTileHandoff;
import dev.immersiveportals.classic.client.RemoteBlocks;
import dev.immersiveportals.classic.client.RemoteTiles;
import dev.immersiveportals.classic.client.SceneActors;
import dev.immersiveportals.classic.client.SceneLights;
import dev.immersiveportals.classic.core.geom.Rect2D;
import dev.immersiveportals.classic.core.math.Box3D;
import dev.immersiveportals.classic.core.math.LookAngles;
import dev.immersiveportals.classic.core.math.Mat3D;
import dev.immersiveportals.classic.core.math.Vec3D;
import dev.immersiveportals.classic.core.plan.ViewCone;
import dev.immersiveportals.classic.core.portal.PortalFlags;
import dev.immersiveportals.classic.core.portal.PortalSnapshot;
import dev.immersiveportals.classic.mixins.early.AccessorWorldRenderPass;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;

public class PortalActors {

    private static final FloatBuffer TRANSFORM = BufferUtils.createFloatBuffer(16);
    private static final Set<Class<?>> WARNED = new HashSet<>();
    private static Entity projection;

    private final List<Actor> actors;
    private final List<TileEntity> tiles = new ArrayList<>();
    private final List<PortalStaticTile> staticTiles = new ArrayList<>();
    private final Vec3D eye;
    private final float viewYaw;
    private final float viewPitch;
    private final float partialTicks;
    private final Mat3D transform;
    private final PortalActors projected;
    private final PortalActorClip nativeClip;
    private final Projection projectionClip;
    private PortalActors extraCasters;
    private List<Rect2D> footprints;
    private boolean arrival;

    public interface ShadowFilter {

        boolean entity(Entity entity);

        boolean tile(double x, double y, double z);
    }

    private record Actor(Entity entity, IBlockAccess snapshot, ActorMotion.Sample sample, Vec3D point,
        int projectedLight) {

        private Actor(Entity entity, IBlockAccess snapshot, ActorMotion.Sample sample, float partial) {
            this(entity, snapshot, sample, snapshot == null ? null : position(entity, sample, partial), -1);
        }
    }

    private record TranslucentTile(TileEntity tile, double distance) {}

    private record Projection(PortalSnapshot portal, Vec3D eye, boolean target) {}

    private enum Selection {
        ALL,
        ENTITIES,
        NON_PLAYER,
        PLAYER,
        TILES,
        LIGHTS
    }

    public PortalActors(Minecraft mc, PortalTerrain terrain, PortalSnapshot portal, PortalCamera camera, ViewCone cone,
        int dimension, Vec3D exit, int radius, List<PortalSectionMesh> meshes, float partialTicks) {
        this(mc, terrain, portal, camera, cone, dimension, exit, radius, meshes, null, partialTicks);
    }

    public PortalActors(Minecraft mc, PortalTerrain terrain, PortalSnapshot portal, PortalCamera camera, ViewCone cone,
        int dimension, Vec3D exit, int radius, List<PortalSectionMesh> meshes, List<PortalSectionMesh> shadowMeshes,
        float partialTicks) {
        actors = new ArrayList<>();
        this.partialTicks = partialTicks;
        transform = null;
        eye = camera.eye();
        nativeClip = PortalActorClip.enabled(portal) ? new PortalActorClip(portal, true, eye, partialTicks) : null;
        projectionClip = null;
        projected = nativeClip == null ? null
            : projected(mc, terrain, portal, camera, partialTicks, false, shadowMeshes != null);
        viewYaw = camera.actorYaw(camera.forward(), null);
        viewPitch = (float) LookAngles.pitchOf(camera.forward());
        boolean local = dimension == mc.theWorld.provider.dimensionId;
        arrival = local && portal == null;
        /*
         * A late native tile upload can require a local batch after the remote actors have expired.
         */
        if (arrival && !PortalHandoff.showActors(dimension)) return;
        int reach = radius * 16 + 16;
        var area = Box3D.around(exit, reach, reach, reach);
        // A nearby caster can shade the exit even when the aperture hides the actor itself.
        var nearby = shadowMeshes == null ? null : Box3D.around(exit, 32, 32, 32);
        var viewer = PortalPlayerPass.actor(mc);
        if (local && portal != null) {
            if (viewer != null) collectEntity(mc, viewer, null, area, camera, cone, nearby);
            // Match RenderGlobal's entity list. A collision query walks every exit chunk and also returns parts.
            for (Entity entity : mc.theWorld.getLoadedEntityList()) {
                if (PortalPlayerPass.replaces(viewer, entity) || entity.worldObj != mc.theWorld
                    || !entity.addedToChunk && entity != mc.renderViewEntity) continue;
                if (entity == mc.renderViewEntity && !portal.hasFlag(PortalFlags.SHOW_SELF)
                    && !portal.hasFlag(PortalFlags.MIRROR)
                    && mc.gameSettings.thirdPersonView == 0) {
                    continue;
                }
                collectEntity(mc, entity, null, area, camera, cone, nearby);
            }
        }
        IBlockAccess remote = terrain.blocks(dimension);
        if (portal != null) {
            if (local) {
                for (var weather : mc.theWorld.weatherEffects) {
                    if (weather instanceof EntityLightningBolt bolt && !bolt.isDead)
                        addLightning(bolt, mc.theWorld, camera, cone, area);
                }
            } else if (remote instanceof RemoteBlocks blocks) {
                var bolt = blocks.lightning();
                if (bolt != null) addLightning(bolt, remote, camera, cone, area);
            }
        }
        World liveWorld = portal != null && local ? mc.theWorld : null;
        boolean separateShadows = shadowMeshes != null && shadowMeshes != meshes;
        Set<PortalSectionMesh> visibleTiles = null;
        for (var mesh : meshes) {
            if (!mesh.hasTiles()) continue;
            if (separateShadows) {
                if (visibleTiles == null) visibleTiles = new HashSet<>();
                visibleTiles.add(mesh);
            }
            collectTiles(mesh, liveWorld, remote, camera, cone, nearby);
        }
        if (separateShadows) {
            for (var mesh : shadowMeshes) {
                if (!mesh.hasTiles()) continue;
                if (visibleTiles != null && visibleTiles.contains(mesh)) continue;
                collectTiles(mesh, liveWorld, remote, null, cone, nearby);
            }
        }
        if (remote != null) {
            for (Entity entity : terrain.entities(dimension)) {
                if (PortalPlayerPass.replaces(viewer, entity)
                    || local && SceneActors.nativeVisible(mc.theWorld, entity, arrival)) continue;
                collectEntity(mc, entity, remote, area, camera, cone, nearby);
            }
        }
    }

    private PortalActors(PortalActors view) {
        actors = new ArrayList<>();
        partialTicks = view.partialTicks;
        eye = view.eye;
        viewYaw = view.viewYaw;
        viewPitch = view.viewPitch;
        projected = null;
        transform = view.transform;
        nativeClip = view.nativeClip;
        projectionClip = view.projectionClip;
    }

    private PortalActors extraCasters() {
        if (extraCasters == null) extraCasters = new PortalActors(this);
        return extraCasters;
    }

    private void collectTiles(PortalSectionMesh mesh, World live, IBlockAccess remote, PortalCamera camera,
        ViewCone cone, Box3D nearby) {
        if (mesh.departureTiles() != null && remote instanceof RemoteBlocks blocks) {
            if (blocks.ipclassic$hasSection(mesh.sectionX(), mesh.sectionY(), mesh.sectionZ())) {
                collectReturnTiles(mesh, blocks, camera, cone, nearby);
            } else {
                var models = mesh.staticTiles();
                for (int i = 0; i < models.size(); i++) {
                    var model = models.get(i);
                    var pending = model.pending(blocks);
                    if (pending != model) models.set(i, pending);
                    collectStaticTile(pending, camera, cone, nearby);
                }
            }
            return;
        }
        for (var tile : mesh.tiles()) {
            try {
                var world = tile.getWorldObj();
                if (tile.isInvalid() || world == null) continue;
                if (world == remote) {
                    if (world.getTileEntity(tile.xCoord, tile.yCoord, tile.zCoord) != tile) continue;
                } else if (world != live) continue;
                collectTile(tile, camera, cone, nearby);
            } catch (RuntimeException | LinkageError failure) {
                warn(tile, failure);
            }
        }
        for (var tile : mesh.staticTiles()) collectStaticTile(tile, camera, cone, nearby);
    }

    /*
     * Resolve saved positions only against the current subscription.
     */
    private void collectReturnTiles(PortalSectionMesh mesh, RemoteBlocks blocks, PortalCamera camera, ViewCone cone,
        Box3D nearby) {
        int sx = mesh.sectionX(), sy = mesh.sectionY(), sz = mesh.sectionZ();
        var section = blocks.sectionData(sx, sy, sz);
        if (section == null || !section.hasBlocks()) return;
        for (int cell : mesh.departureTiles()) {
            int x = (sx << 4) + (cell & 15), y = (sy << 4) + (cell >> 8), z = (sz << 4) + (cell >> 4 & 15);
            var block = section.block(cell);
            try {
                var tile = blocks.getTileEntity(x, y, z);
                if (tile == null) {
                    if (!PortalStaticTile.supported(block)) continue;
                    var model = PortalStaticTile.capture(blocks, block, x, y, z);
                    if (model != null) collectStaticTile(model, camera, cone, nearby);
                } else if (tile.getWorldObj() == blocks && !tile.isInvalid()
                    && TileEntityRendererDispatcher.instance.hasSpecialRenderer(tile)) {
                        collectTile(tile, camera, cone, nearby);
                    }
            } catch (RuntimeException | LinkageError failure) {
                warn(block, failure);
            }
        }
    }

    private void collectTile(TileEntity tile, PortalCamera camera, ViewCone cone, Box3D nearby) {
        if (!(tile.getDistanceFrom(eye.x(), eye.y(), eye.z()) < tile.getMaxRenderDistanceSquared())) return;
        if (camera != null && visible(tile.getRenderBoundingBox(), camera, cone)) {
            tiles.add(tile);
        } else if (nearby != null && (camera == null || nearTile(tile, nearby))) {
            extraCasters().tiles.add(tile);
        }
    }

    private void collectStaticTile(PortalStaticTile tile, PortalCamera camera, ViewCone cone, Box3D nearby) {
        if (camera != null && camera.intersects(tile.bounds()) && cone.mayContain(tile.bounds())) {
            staticTiles.add(tile);
        } else if (nearby != null && (camera == null || nearby.intersects(tile.bounds()))) {
            extraCasters().staticTiles.add(tile);
        }
    }

    private static boolean nearTile(TileEntity tile, Box3D nearby) {
        return tile.xCoord < nearby.maxX() && tile.xCoord + 1 > nearby.minX()
            && tile.yCoord < nearby.maxY()
            && tile.yCoord + 1 > nearby.minY()
            && tile.zCoord < nearby.maxZ()
            && tile.zCoord + 1 > nearby.minZ();
    }

    private PortalActors(PortalCamera camera, PortalActorSlice slice, float partialTicks, List<Actor> actors,
        Projection projectionClip) {
        this.actors = actors;
        this.partialTicks = partialTicks;
        projected = null;
        nativeClip = null;
        this.projectionClip = projectionClip;
        transform = slice.transform()
            .linear();
        var inverse = slice.transform()
            .inverse();
        eye = inverse.applyPoint(camera.eye());
        var forward = inverse.applyDirection(camera.forward());
        viewYaw = camera.actorYaw(forward, inverse);
        viewPitch = (float) LookAngles.pitchOf(forward);
    }

    private void collectEntity(Minecraft mc, Entity entity, IBlockAccess source, Box3D area, PortalCamera camera,
        ViewCone cone, Box3D nearby) {
        if (!PortalActorSlice.renderable(entity)) return;
        var sample = ActorMotion.sample(entity, partialTicks);
        var body = PortalActorSlice.body(entity, partialTicks, 0.5, area, sample);
        if (body == null) return;
        if (visible(mc, entity, body, camera, cone)) actors.add(new Actor(entity, source, sample, partialTicks));
        else if (nearby != null && nearby.intersects(body))
            extraCasters().actors.add(new Actor(entity, source, sample, partialTicks));
    }

    private boolean visible(Minecraft mc, Entity entity, Box3D body, PortalCamera camera, ViewCone cone) {
        if (entity.ignoreFrustumCheck || entity.riddenByEntity == mc.thePlayer) return true;
        try {
            if (camera.intersects(body) && cone.mayContain(body)
                && (entity == mc.renderViewEntity || entity.isInRangeToRender3d(eye.x(), eye.y(), eye.z())))
                return true;
            if (!(entity instanceof EntityLiving living)) return false;
            var holder = living.getLeashed() ? living.getLeashedToEntity() : null;
            if (holder == null || holder.worldObj != entity.worldObj || !PortalActorSlice.renderable(holder))
                return false;
            var leash = body.union(PortalActorSlice.body(holder, partialTicks));
            return camera.intersects(leash) && cone.mayContain(leash);
        } catch (RuntimeException | LinkageError failure) {
            warn(entity, failure);
            return false;
        }
    }

    private void addLightning(EntityLightningBolt bolt, IBlockAccess blocks, PortalCamera camera, ViewCone cone,
        Box3D area) {
        if (!PortalActorSlice.renderable(bolt)) return;
        // The entity's small collision box only covers its base. The vanilla bolt extends far above it.
        var bounds = new Box3D(
            bolt.posX - 16,
            bolt.posY,
            bolt.posZ - 16,
            bolt.posX + 16,
            bolt.posY + 128,
            bolt.posZ + 16);
        if (area.intersects(bounds) && camera.intersects(bounds) && cone.mayContain(bounds))
            actors.add(new Actor(bolt, blocks, null, partialTicks));
    }

    /**
     * Render the part of an exit-side actor protruding into the observer's own world.
     */
    public static PortalActors foreground(Minecraft mc, PortalTerrain terrain, PortalSnapshot portal,
        PortalCamera camera, float partialTicks) {
        return projected(mc, terrain, portal, camera, partialTicks, true, false);
    }

    protected static PortalActors foregroundShadow(Minecraft mc, PortalTerrain terrain, PortalSnapshot portal,
        PortalCamera camera, float partialTicks) {
        return projected(mc, terrain, portal, camera, partialTicks, true, true);
    }

    private static PortalActors projected(Minecraft mc, PortalTerrain terrain, PortalSnapshot portal,
        PortalCamera camera, float partialTicks, boolean fromExit, boolean shadows) {
        if (!PortalActorClip.enabled(portal)) return null;
        var slice = new PortalActorSlice(portal, fromExit, partialTicks, camera.eye());
        var actors = new ArrayList<Actor>();
        int dimension = Integer.parseInt(fromExit ? portal.dimension() : portal.targetDimension());
        var light = dimension == mc.theWorld.provider.dimensionId ? mc.theWorld : terrain.blocks(dimension);
        slice.collect(mc, terrain, shadows, (entity, blocks, sample) -> {
            var point = position(entity, sample, partialTicks);
            actors.add(new Actor(entity, blocks, sample, point, projectedLight(entity, light, slice, point)));
        });
        if (actors.isEmpty()) return null;
        var clip = fromExit && !shadows ? null : new Projection(portal, camera.eye(), !fromExit);
        var batch = new PortalActors(camera, slice, partialTicks, actors, clip);
        if (PortalBodyClip.needed(portal.shape())
            && (clip == null || !PortalActorClip.analytic(portal) && PortalBodyClip.contour(portal.shape())
                .parts(true)
                .size() > 1)) {
            batch.footprints = new ArrayList<>(actors.size());
            for (var actor : actors) batch.footprints.add(slice.footprint(actor.entity(), actor.sample()));
        }
        return batch;
    }

    private static Vec3D position(Entity entity, ActorMotion.Sample sample, float partial) {
        if (sample != null) return sample.position();
        if (entity.ticksExisted == 0) return new Vec3D(entity.posX, entity.posY, entity.posZ);
        return new Vec3D(
            entity.lastTickPosX + (entity.posX - entity.lastTickPosX) * partial,
            entity.lastTickPosY + (entity.posY - entity.lastTickPosY) * partial,
            entity.lastTickPosZ + (entity.posZ - entity.lastTickPosZ) * partial);
    }

    /*
     * A protruding body is lit in the receiving world before the source snapshot redirects world queries.
     */
    private static int projectedLight(Entity entity, IBlockAccess world, PortalActorSlice slice, Vec3D point) {
        if (world == null) return -1;
        try {
            var eye = slice.projectedEye(point.add(0, ActorMotion.eyeOffset(entity), 0));
            int x = (int) Math.floor(eye.x()), y = (int) Math.floor(eye.y()), z = (int) Math.floor(eye.z());
            if (world instanceof RemoteBlocks blocks) {
                if (!blocks.hasColumn(x >> 4, z >> 4)) return -1;
            } else if (world instanceof World live && !live.blockExists(x, y, z)) return -1;
            return SceneLights.sample(world, x, y, z, 0);
        } catch (RuntimeException | LinkageError failure) {
            warn(entity, failure);
            return -1;
        }
    }

    public int actorCount() {
        return actors.size();
    }

    public PortalActors within(Rect2D part) {
        if (footprints == null) return this;
        PortalActors selected = null;
        for (int i = 0; i < footprints.size(); i++) {
            if (!part.overlaps(footprints.get(i))) continue;
            if (footprints.size() == 1) return this;
            if (selected == null) selected = new PortalActors(this);
            selected.actors.add(actors.get(i));
        }
        return selected;
    }

    public static PortalActors arriving(Minecraft mc, PortalTerrain terrain, PortalCamera camera, Vec3D focus,
        int radius, List<PortalSectionMesh> meshes, float partialTicks) {
        // Only draw proxies until the normal entity tracker takes over in the destination.
        return new PortalActors(
            mc,
            terrain,
            null,
            camera,
            ViewCone.UNBOUNDED,
            mc.theWorld.provider.dimensionId,
            focus,
            radius,
            meshes,
            partialTicks);
    }

    /*
     * A live tile replaces its matching preview in both Forge passes before the native mesh arrives.
     */
    protected void mergeLandingTiles(World world, PortalCamera camera, Set<TileEntity> waiting,
        List<PortalStaticTile> models) {
        for (var model : models) {
            if (camera.intersects(model.bounds()) && !staticTiles.contains(model)) staticTiles.add(model);
        }
        if (!tiles.isEmpty() || !staticTiles.isEmpty()) {
            var provider = world.getChunkProvider();
            if (provider != null && provider.getClass() == ChunkProviderClient.class) {
                for (var entries = tiles.listIterator(); entries.hasNext();) {
                    var tile = entries.next();
                    if (!(tile.getWorldObj() instanceof RemoteBlocks remote)) continue;
                    int x = tile.xCoord, y = tile.yCoord, z = tile.zCoord;
                    var chunk = landingColumn(world, provider, x, z);
                    if (chunk == null) continue;
                    if (landingBlockChanged(
                        chunk,
                        x,
                        y,
                        z,
                        remote.getBlock(x, y, z),
                        remote.getBlockMetadata(x, y, z))) {
                        entries.remove();
                        continue;
                    }
                    /*
                     * A new controller can have the same block and metadata before the first native tile list arrives.
                     */
                    if (!(tile instanceof RemoteTiles.Incremental)) continue;
                    var live = chunk.getTileEntityUnsafe(x & 15, y, z & 15);
                    if (live == null || live.getClass() != tile.getClass()
                        || waiting.contains(live)
                        || live.xCoord != x
                        || live.yCoord != y
                        || live.zCoord != z) continue;
                    try {
                        if (live instanceof RemoteTiles.Incremental host && !host.ipclassic$awaitingDescription()
                            && TileEntityRendererDispatcher.instance.hasSpecialRenderer(live)
                            && visibleLandingTile(world, camera, live)) entries.set(live);
                    } catch (RuntimeException | LinkageError failure) {
                        warn(live, failure);
                    }
                }
                if (!staticTiles.isEmpty()) staticTiles.removeIf(model -> {
                    var box = model.bounds();
                    int x = (int) box.minX(), y = (int) box.minY(), z = (int) box.minZ();
                    var chunk = landingColumn(world, provider, x, z);
                    return chunk != null && landingBlockChanged(chunk, x, y, z, model.block(), model.metadata());
                });
            }
        }
        int previews = tiles.size();
        addLandingTiles(world, camera, waiting);
        if (previews == tiles.size()) return;
        boolean pending = PortalHandoff.awaitingPosition(world.provider.dimensionId);
        if (previews == 0 && staticTiles.isEmpty()) {
            for (int i = 0; i < tiles.size(); i++) tiles.set(i, PortalTileHandoff.landingTile(tiles.get(i), pending));
            return;
        }
        var selected = new Long2ObjectOpenHashMap<TileEntity>(tiles.size());
        for (int i = 0; i < tiles.size(); i++) {
            var tile = tiles.get(i);
            long position = tilePosition(tile.xCoord, tile.yCoord, tile.zCoord);
            if (i >= previews) {
                var preview = selected.get(position);
                if (preview != null && PortalTileHandoff.preferPreview(preview, tile, pending)) continue;
                if (preview == null) {
                    tile = PortalTileHandoff.landingTile(tile, pending);
                    tiles.set(i, tile);
                }
            }
            selected.put(position, tile);
        }
        tiles.removeIf(tile -> selected.get(tilePosition(tile.xCoord, tile.yCoord, tile.zCoord)) != tile);
        if (!staticTiles.isEmpty()) staticTiles.removeIf(model -> {
            var box = model.bounds();
            return selected.containsKey(tilePosition((int) box.minX(), (int) box.minY(), (int) box.minZ()));
        });
    }

    private static Chunk landingColumn(World world, IChunkProvider provider, int x, int z) {
        var chunk = provider.provideChunk(x >> 4, z >> 4);
        return chunk != null && chunk.worldObj == world
            && !chunk.isEmpty()
            && chunk.isChunkLoaded
            && chunk.isTerrainPopulated
            && chunk.xPosition == x >> 4
            && chunk.zPosition == z >> 4 ? chunk : null;
    }

    /*
     * A populated column can replace a machine with air without sending a new tile.
     */
    private static boolean landingBlockChanged(Chunk chunk, int x, int y, int z, Block block, int metadata) {
        return chunk.getBlock(x & 15, y, z & 15) != block || chunk.getBlockMetadata(x & 15, y, z & 15) != metadata;
    }

    private boolean visibleLandingTile(World world, PortalCamera camera, TileEntity tile) {
        return !tile.isInvalid() && tile.getWorldObj() == world
            && tile.getDistanceFrom(eye.x(), eye.y(), eye.z()) < tile.getMaxRenderDistanceSquared()
            && visible(tile.getRenderBoundingBox(), camera, ViewCone.UNBOUNDED);
    }

    private static long tilePosition(int x, int y, int z) {
        return (x & 0x3ffffffL) << 34 | (z & 0x3ffffffL) << 8 | y & 255;
    }

    protected void addLandingTiles(World world, PortalCamera camera, Set<TileEntity> waiting) {
        for (var tile : waiting) {
            try {
                if (!visibleLandingTile(world, camera, tile)) continue;
                var column = world.getChunkFromChunkCoords(tile.xCoord >> 4, tile.zCoord >> 4);
                if (column != null && column.worldObj == world
                    && !column.isEmpty()
                    && column.isChunkLoaded
                    && column.isTerrainPopulated
                    && column.getTileEntityUnsafe(tile.xCoord & 15, tile.yCoord, tile.zCoord & 15) == tile)
                    tiles.add(tile);
            } catch (RuntimeException | LinkageError failure) {
                warn(tile, failure);
            }
        }
    }

    public boolean isEmpty() {
        return projected == null && actors.isEmpty() && tiles.isEmpty() && staticTiles.isEmpty();
    }

    public boolean hasShadowCasters() {
        return extraCasters != null || !isEmpty();
    }

    private static boolean visible(AxisAlignedBB box, PortalCamera camera, ViewCone cone) {
        if (box == null || box == TileEntity.INFINITE_EXTENT_AABB) {
            return true;
        }
        double x = box.minX - 0.5, y = box.minY - 0.5, z = box.minZ - 0.5;
        double endX = box.maxX + 0.5, endY = box.maxY + 0.5, endZ = box.maxZ + 0.5;
        return camera.intersects(x, y, z, endX, endY, endZ) && cone.mayContain(x, y, z, endX, endY, endZ);
    }

    public void draw(int pass) {
        draw(pass, Selection.ALL, null);
    }

    public void shadowEntities(boolean playerOnly, boolean spectator, ShadowFilter filter) {
        if (playerOnly && spectator) return;
        draw(0, playerOnly ? Selection.PLAYER : spectator ? Selection.NON_PLAYER : Selection.ENTITIES, filter);
    }

    public void shadowTiles(boolean lightsOnly, ShadowFilter filter) {
        draw(0, lightsOnly ? Selection.LIGHTS : Selection.TILES, filter);
    }

    private void draw(int pass, Selection selection, ShadowFilter filter) {
        // A projected entity has a source-space bounding box. Keep the existing doorway intersection test.
        if (projected != null && selection != Selection.TILES && selection != Selection.LIGHTS)
            projected.draw(pass, selection, null);
        if (selection != Selection.ALL && extraCasters != null) extraCasters.drawBatch(pass, selection, filter);
        if (transform == null) {
            drawBatch(pass, selection, filter);
            return;
        }
        if (projectionClip != null) {
            drawProjected(pass, selection);
            return;
        }
        drawTransformed(pass, selection);
    }

    private void drawProjected(int pass, Selection selection) {
        var portal = projectionClip.portal();
        boolean analytic = PortalActorClip.analytic(portal);
        var parts = analytic ? null
            : PortalBodyClip.contour(portal.shape())
                .parts(true);
        int remaining = actors.size() + PortalTerrainPass.EXTRA_BODY_DRAWS;
        int count = analytic ? 1 : parts.size();
        boolean drawn = false;
        for (int i = 0; i < count && remaining > 0; i++) {
            var part = analytic ? null : parts.get(i);
            var group = count == 1 ? this : within(part.bounds());
            if (group == null || group.actorCount() > remaining) continue;
            try (var clip = PortalCurveClip.actor(portal, part, projectionClip.eye(), projectionClip.target(), false)) {
                if (clip == null) {
                    /*
                     * The normal exit still has its oblique near plane. A full caster has no such protection.
                     */
                    if (!drawn && selection == Selection.ALL) drawTransformed(pass, selection);
                    return;
                }
                group.drawTransformed(pass, selection);
                remaining -= group.actorCount();
                drawn = true;
            }
        }
    }

    private void drawTransformed(int pass, Selection selection) {
        // Render relative to the inverse-warped eye. Only the linear transform belongs in the
        // model matrix, keeping large world coordinates out of the single-precision translation.
        GL11.glMatrixMode(GL11.GL_MODELVIEW);
        GL11.glPushMatrix();
        try {
            var m = transform;
            TRANSFORM.clear();
            TRANSFORM.put((float) m.m00())
                .put((float) m.m10())
                .put((float) m.m20())
                .put(0);
            TRANSFORM.put((float) m.m01())
                .put((float) m.m11())
                .put((float) m.m21())
                .put(0);
            TRANSFORM.put((float) m.m02())
                .put((float) m.m12())
                .put((float) m.m22())
                .put(0);
            TRANSFORM.put(0)
                .put(0)
                .put(0)
                .put(1)
                .flip();
            GL11.glMultMatrix(TRANSFORM);
            drawBatch(pass, selection, null);
        } finally {
            GL11.glMatrixMode(GL11.GL_MODELVIEW);
            GL11.glPopMatrix();
        }
    }

    private void drawBatch(int pass, Selection selection, ShadowFilter filter) {
        boolean entities = selection != Selection.TILES && selection != Selection.LIGHTS && !actors.isEmpty();
        boolean blocks = (selection == Selection.ALL || selection == Selection.TILES || selection == Selection.LIGHTS)
            && (!tiles.isEmpty() || pass == 0 && !staticTiles.isEmpty());
        if (!entities && !blocks) return;
        int previous = MinecraftForgeClient.getRenderPass();
        int previousWorldPass = ForgeHooksClient.getWorldRenderPass();
        float lightX = OpenGlHelper.lastBrightnessX;
        float lightY = OpenGlHelper.lastBrightnessY;
        GL11.glPushAttrib(GL11.GL_ALL_ATTRIB_BITS);
        try (CameraScope ignored = new CameraScope(eye, viewYaw, viewPitch, arrival)) {
            ForgeHooksClient.setRenderPass(pass);
            AccessorWorldRenderPass.ipclassic$setWorldRenderPass(pass);
            RenderHelper.enableStandardItemLighting();
            if (entities) {
                ActorBindings bindings = null;
                var client = Minecraft.getMinecraft();
                var player = client.thePlayer;
                for (Actor actor : actors) {
                    if (actor.entity().isDead || actor.entity().boundingBox == null) continue;
                    if (selection == Selection.ALL && transform != null
                        && actor.entity() == client.renderViewEntity
                        && client.gameSettings.thirdPersonView == 0) continue;
                    if (selection == Selection.NON_PLAYER && actor.entity() == player) continue;
                    if (selection == Selection.PLAYER
                        && (player == null || actor.entity() != player && actor.entity() != player.ridingEntity
                            && actor.entity() != player.riddenByEntity))
                        continue;
                    if (selection != Selection.ALL && actor.entity() instanceof EntityLightningBolt) continue;
                    try {
                        if (filter != null && !filter.entity(selection == Selection.PLAYER ? player : actor.entity()))
                            continue;
                        if (!actor.entity()
                            .shouldRenderInPass(pass)) continue;
                        /*
                         * The opaque pass can consume the last startup frame before pass one.
                         */
                        if (arrival && pass == 1 && SceneActors.nativeVisible(client.theWorld, actor.entity(), true))
                            continue;
                        if (bindings == null) bindings = new ActorBindings();
                        drawIsolated(actor, null, bindings);
                    } catch (RuntimeException | LinkageError failure) {
                        warn(actor.entity(), failure);
                    }
                }
            }
            if (blocks) PortalShaders.drawBlockEntities(() -> drawTiles(pass, selection, filter));
        } finally {
            AccessorWorldRenderPass.ipclassic$setWorldRenderPass(previousWorldPass);
            ForgeHooksClient.setRenderPass(previous);
            GL11.glPopAttrib();
            OpenGlHelper.setLightmapTextureCoords(OpenGlHelper.lightmapTexUnit, lightX, lightY);
        }
    }

    private void drawTiles(int pass, Selection selection, ShadowFilter filter) {
        // The block entity shader can bind a different framebuffer and program from the entity shader.
        ActorBindings bindings = null;
        boolean shadow = selection != Selection.ALL;
        boolean lightsOnly = selection == Selection.LIGHTS;
        boolean sort = pass == 1 && tiles.size() > 1 && PortalCompatibility.sortTranslucentTiles();
        List<TranslucentTile> translucent = null;
        for (TileEntity tile : tiles) {
            try {
                if (tile.isInvalid() || tile.getWorldObj() == null) continue;
                if (filter != null && !filter.tile(tile.xCoord, tile.yCoord, tile.zCoord)) continue;
                if (shadow && !PortalCompatibility
                    .castsTileShadow(tile.getBlockType(), tile.getDistanceFrom(eye.x(), eye.y(), eye.z()))) continue;
                if (lightsOnly && tile.getBlockType()
                    .getLightValue(tile.getWorldObj(), tile.xCoord, tile.yCoord, tile.zCoord) <= 0) continue;
                if (!tile.shouldRenderInPass(pass)) continue;
                if (sort) {
                    if (translucent == null) translucent = new ArrayList<>();
                    translucent.add(new TranslucentTile(tile, tile.getDistanceFrom(eye.x(), eye.y(), eye.z())));
                    continue;
                }
                if (bindings == null) bindings = new ActorBindings();
                drawIsolated(null, tile, bindings);
            } catch (RuntimeException | LinkageError failure) {
                warn(tile, failure);
            }
        }
        if (translucent != null && !translucent.isEmpty()) {
            // Celeritas orders the second pass by the active camera. Its main-world camera is wrong inside a portal.
            translucent.sort(
                Comparator.comparingDouble(TranslucentTile::distance)
                    .reversed());
            bindings = new ActorBindings();
            for (var entry : translucent) {
                var tile = entry.tile();
                try {
                    if (!tile.isInvalid() && tile.getWorldObj() != null) drawIsolated(null, tile, bindings);
                } catch (RuntimeException | LinkageError failure) {
                    warn(tile, failure);
                }
            }
        }
        if (pass == 0) {
            for (var tile : staticTiles) {
                try {
                    if (filter != null && !filter.tile(
                        tile.bounds()
                            .minX(),
                        tile.bounds()
                            .minY(),
                        tile.bounds()
                            .minZ()))
                        continue;
                    if (shadow && !PortalCompatibility.castsTileShadow(
                        tile.block(),
                        tile.bounds()
                            .center()
                            .distanceSquaredTo(eye)))
                        continue;
                    if (lightsOnly && tile.block()
                        .getLightValue() <= 0) continue;
                    PortalCompatibility.staticTile(tile, eye);
                } catch (RuntimeException | LinkageError failure) {
                    warn(tile.block(), failure);
                }
            }
        }
    }

    private void drawIsolated(Actor actor, TileEntity tile, ActorBindings bindings) {
        var blocks = actor == null ? tile.getWorldObj() : actor.snapshot();
        boolean localTile = arrival && tile != null && !(blocks instanceof RemoteBlocks);
        if (localTile && (blocks == null || blocks != Minecraft.getMinecraft().theWorld)) return;
        if (!bindings.tessellator.prepare()) return;
        boolean complete = false;
        try (var ignored = PortalRenderAccess.enter(blocks, localTile && bindings.tileWorld != blocks)) {
            GL11.glPushAttrib(GL11.GL_ALL_ATTRIB_BITS);
            GL11.glPushClientAttrib(GL11.GL_CLIENT_VERTEX_ARRAY_BIT | GL11.GL_CLIENT_PIXEL_STORE_BIT);
            GL11.glMatrixMode(GL11.GL_MODELVIEW);
            GL11.glPushMatrix();
            if (blocks instanceof World world && (localTile || world instanceof RemoteBlocks)) {
                /*
                 * The first terrain pass can precede the dispatcher's world update.
                 */
                RenderManager.instance.worldObj = world;
                TileEntityRendererDispatcher.instance.field_147550_f = world;
            }
            if (actor != null) {
                try (var clip = nativeClip == null ? null : nativeClip.nativeBody(actor.entity(), actor.sample())) {
                    drawEntity(actor);
                }
            } else if (blocks instanceof RemoteBlocks remote) {
                if (tile instanceof TileEntityChest chest) chest.adjacentChestChecked = false;
                int light = tileLight(remote, tile.xCoord, tile.yCoord, tile.zCoord);
                OpenGlHelper.setLightmapTextureCoords(OpenGlHelper.lightmapTexUnit, light & 65535, light >>> 16);
                GL11.glColor4f(1, 1, 1, 1);
                TileEntityRendererDispatcher.instance.renderTileEntityAt(
                    tile,
                    tile.xCoord - eye.x(),
                    tile.yCoord - eye.y(),
                    tile.zCoord - eye.z(),
                    partialTicks);
            } else {
                TileEntityRendererDispatcher.instance.renderTileEntity(tile, partialTicks);
            }
            complete = true;
        } finally {
            bindings.restore(complete);
        }
    }

    private static int tileLight(RemoteBlocks world, int x, int y, int z) {
        var block = world.getBlock(x, y, z);
        if (PortalShaders.materialGeneration() < 0 || !block.getUseNeighborBrightness() || block.getLightOpacity() != 0)
            return SceneLights.sample(world, x, y, z, 0);
        // Match Angelica's tile light sampling without borrowing dynamic lights from the source dimension.
        int sky = world.provider.hasNoSky ? 0 : world.getSavedLightValue(EnumSkyBlock.Sky, x, y, z);
        int emitted = Math
            .max(world.getSavedLightValue(EnumSkyBlock.Block, x, y, z), block.getLightValue(world, x, y, z));
        return SceneLights.apply(world, x, y, z, sky << 20 | emitted << 4);
    }

    public static boolean projected(Entity entity) {
        return projection == entity;
    }

    private void drawEntity(Actor actor) {
        Entity entity = actor.entity();
        if (actor.snapshot() == null && transform == null) {
            RenderManager.instance.renderEntityStatic(entity, partialTicks, true);
            return;
        }
        var sample = actor.sample();
        var point = actor.point();
        float yaw = entity.prevRotationYaw + (entity.rotationYaw - entity.prevRotationYaw) * partialTicks;
        int light = actor.projectedLight();
        if (entity.isBurning()) light = 0xf000f0;
        if (light < 0) light = actor.snapshot() == null ? entity.getBrightnessForRender(partialTicks)
            : SceneLights.sample(
                actor.snapshot(),
                (int) Math.floor(point.x()),
                (int) Math.floor(point.y() + ActorMotion.eyeOffset(entity)),
                (int) Math.floor(point.z()),
                0);
        OpenGlHelper.setLightmapTextureCoords(OpenGlHelper.lightmapTexUnit, light & 65535, light >>> 16);
        GL11.glColor4f(1, 1, 1, 1);
        var relative = point.sub(eye);
        var previous = projection;
        try (var pose = sample == null ? null : sample.apply(entity, relative.x(), relative.y(), relative.z())) {
            if (sample != null) yaw = sample.rotation(yaw);
            /*
             * Let the dispatcher handle materials and fire. A projected shadow would sample the wrong world.
             */
            projection = transform == null ? null : entity;
            RenderManager.instance
                .func_147939_a(entity, relative.x(), relative.y(), relative.z(), yaw, partialTicks, true);
        } finally {
            projection = previous;
        }
    }

    private static void warn(Object object, Throwable failure) {
        if (WARNED.add(object.getClass())) {
            ImmersivePortals.LOG.warn("Skipping an incompatible portal renderer for {}", object.getClass(), failure);
        }
    }

    protected static Class<?> bindingsType() {
        return ActorBindings.class;
    }

    private static class ActorBindings extends PortalRenderState.Bindings {

        private final int model = GL11.glGetInteger(GL11.GL_MODELVIEW_STACK_DEPTH);
        private final int projection = GL11.glGetInteger(GL11.GL_PROJECTION_STACK_DEPTH);
        private final int activeTexture = GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE);
        private final int texture = GL11.glGetInteger(GL11.GL_TEXTURE_STACK_DEPTH);
        private final int diffuse = otherTextureDepth(OpenGlHelper.defaultTexUnit);
        private final int lightmap = otherTextureDepth(OpenGlHelper.lightmapTexUnit);
        private final int attributes = GL11.glGetInteger(GL11.GL_ATTRIB_STACK_DEPTH);
        private final int clients = GL11.glGetInteger(GL11.GL_CLIENT_ATTRIB_STACK_DEPTH);
        private final int pass = MinecraftForgeClient.getRenderPass();
        private final int worldPass = ForgeHooksClient.getWorldRenderPass();
        private final World entityWorld = RenderManager.instance.worldObj;
        private final World tileWorld = TileEntityRendererDispatcher.instance.field_147550_f;
        private final PortalTessellatorState tessellator = new PortalTessellatorState(Tessellator.instance);

        // A renderer can push a texture matrix on one unit and throw while a different unit is active.
        // Record each baseline once for the whole batch. Only failed draws need to inspect these stacks.
        private int otherTextureDepth(int unit) {
            if (unit == activeTexture) return -1;
            try {
                OpenGlHelper.setActiveTexture(unit);
                return GL11.glGetInteger(GL11.GL_TEXTURE_STACK_DEPTH);
            } finally {
                OpenGlHelper.setActiveTexture(activeTexture);
            }
        }

        private void restore(boolean complete) {
            RenderManager.instance.worldObj = entityWorld;
            TileEntityRendererDispatcher.instance.field_147550_f = tileWorld;
            if (MinecraftForgeClient.getRenderPass() != pass) ForgeHooksClient.setRenderPass(pass);
            if (ForgeHooksClient.getWorldRenderPass() != worldPass)
                AccessorWorldRenderPass.ipclassic$setWorldRenderPass(worldPass);
            try (tessellator) {
                if (!complete) {
                    GL11.glMatrixMode(GL11.GL_TEXTURE);
                    unwindTexture(OpenGlHelper.defaultTexUnit, diffuse);
                    unwindTexture(OpenGlHelper.lightmapTexUnit, lightmap);
                    unwindTexture(activeTexture, texture);
                    unwind(GL11.GL_PROJECTION, GL11.GL_PROJECTION_STACK_DEPTH, projection);
                    unwind(GL11.GL_MODELVIEW, GL11.GL_MODELVIEW_STACK_DEPTH, model);
                } else {
                    GL11.glMatrixMode(GL11.GL_MODELVIEW);
                    GL11.glPopMatrix();
                }
            } finally {
                // Restore the draw target before popping its draw-buffer state.
                try {
                    restoreFramebuffers();
                } finally {
                    PortalRenderState.popAttributes(true, complete ? -1 : clients, complete ? -1 : attributes);
                    restoreProgram();
                }
            }
        }

        private static void unwindTexture(int unit, int depth) {
            if (depth < 0) return;
            OpenGlHelper.setActiveTexture(unit);
            PortalRenderState.popMatrices(GL11.GL_TEXTURE_STACK_DEPTH, depth);
        }

        private static void unwind(int mode, int key, int baseline) {
            GL11.glMatrixMode(mode);
            PortalRenderState.popMatrices(key, baseline);
        }
    }

    private static class CameraScope implements AutoCloseable {

        private final RenderManager manager = RenderManager.instance;
        private final TileEntityRendererDispatcher dispatcher = TileEntityRendererDispatcher.instance;
        private final EntityLivingBase entityCamera = manager.livingPlayer;
        private final EntityLivingBase tileCamera = dispatcher.field_147551_g;
        private final Vec3D render = new Vec3D(
            RenderManager.renderPosX,
            RenderManager.renderPosY,
            RenderManager.renderPosZ);
        private final Vec3D viewer = new Vec3D(manager.viewerPosX, manager.viewerPosY, manager.viewerPosZ);
        private final Vec3D tileRender = new Vec3D(
            TileEntityRendererDispatcher.staticPlayerX,
            TileEntityRendererDispatcher.staticPlayerY,
            TileEntityRendererDispatcher.staticPlayerZ);
        private final Vec3D tileViewer = new Vec3D(
            dispatcher.field_147560_j,
            dispatcher.field_147561_k,
            dispatcher.field_147558_l);
        private final float yaw = manager.playerViewY;
        private final float pitch = manager.playerViewX;
        private final float tileYaw = dispatcher.field_147562_h;
        private final float tilePitch = dispatcher.field_147563_i;

        private CameraScope(Vec3D eye, float viewYaw, float viewPitch, boolean arrival) {
            /*
             * RenderGlobal can skip cacheActiveRenderInfo while the destination entity pass starts up.
             */
            var client = Minecraft.getMinecraft();
            var viewer = client.renderViewEntity;
            if ((entityCamera != viewer || tileCamera != viewer) && viewer != null
                && viewer == client.thePlayer
                && viewer.worldObj == client.theWorld
                && (arrival || PortalHandoff.transferringView() && PortalHandoff.showActors(viewer.dimension))) {
                if (stale(entityCamera, viewer)) manager.livingPlayer = viewer;
                if (stale(tileCamera, viewer)) dispatcher.field_147551_g = viewer;
            }
            setPositions(eye, eye, eye, eye);
            manager.playerViewY = dispatcher.field_147562_h = viewYaw;
            manager.playerViewX = dispatcher.field_147563_i = viewPitch;
        }

        private static boolean stale(EntityLivingBase previous, EntityLivingBase viewer) {
            return previous == null || previous.worldObj != viewer.worldObj
                || previous instanceof EntityClientPlayerMP && previous.getEntityId() == viewer.getEntityId();
        }

        private void setPositions(Vec3D render, Vec3D viewer, Vec3D tileRender, Vec3D tileViewer) {
            RenderManager.renderPosX = render.x();
            RenderManager.renderPosY = render.y();
            RenderManager.renderPosZ = render.z();
            manager.viewerPosX = viewer.x();
            manager.viewerPosY = viewer.y();
            manager.viewerPosZ = viewer.z();
            TileEntityRendererDispatcher.staticPlayerX = tileRender.x();
            TileEntityRendererDispatcher.staticPlayerY = tileRender.y();
            TileEntityRendererDispatcher.staticPlayerZ = tileRender.z();
            dispatcher.field_147560_j = tileViewer.x();
            dispatcher.field_147561_k = tileViewer.y();
            dispatcher.field_147558_l = tileViewer.z();
        }

        @Override
        public void close() {
            manager.livingPlayer = entityCamera;
            dispatcher.field_147551_g = tileCamera;
            setPositions(render, viewer, tileRender, tileViewer);
            manager.playerViewY = yaw;
            manager.playerViewX = pitch;
            dispatcher.field_147562_h = tileYaw;
            dispatcher.field_147563_i = tilePitch;
        }
    }
}
