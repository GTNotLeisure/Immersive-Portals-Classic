package dev.immersiveportals.classic.client.render;

import java.lang.ref.WeakReference;
import java.util.Comparator;
import java.util.HashSet;
import java.util.Set;

import net.coderbot.iris.Iris;
import net.coderbot.iris.pipeline.DeferredWorldRenderingPipeline;
import net.coderbot.iris.shaderpack.ShaderPack;
import net.irisshaders.iris.api.v0.IrisApi;
import net.minecraft.client.Minecraft;
import net.minecraft.client.entity.EntityClientPlayerMP;
import net.minecraft.client.particle.EntityBlockDustFX;
import net.minecraft.client.particle.EntityFireworkOverlayFX;
import net.minecraft.client.renderer.EntitySorter;
import net.minecraftforge.event.world.WorldEvent;

import com.google.common.cache.CacheBuilder;
import com.gtnewhorizons.angelica.client.rendering.DeferredDrawBatcher;
import com.gtnewhorizons.angelica.glsm.ffp.FFPVertexLighting;
import com.gtnewhorizons.angelica.glsm.ffp.ParticleQuadMesh;
import com.gtnewhorizons.angelica.glsm.ffp.WeatherQuadMesh;
import com.gtnewhorizons.angelica.rendering.ParticleRunSplitter;
import com.gtnewhorizons.angelica.rendering.celeritas.TerrainVertexFormats;
import com.gtnewhorizons.angelica.rendering.particles.BopParticleDescriptors;
import com.gtnewhorizons.angelica.rendering.particles.ParticleAlphaCutoff;
import com.gtnewhorizons.angelica.rendering.particles.ParticleCaptureTessellator;
import com.gtnewhorizons.angelica.rendering.particles.ParticleCulling;
import com.gtnewhorizons.angelica.rendering.particles.ParticleDescriptor;
import com.gtnewhorizons.angelica.rendering.particles.ParticleDescriptorRegistry;
import com.gtnewhorizons.angelica.rendering.particles.ParticleInstancer;
import com.gtnewhorizons.angelica.rendering.particles.ParticleParams;
import com.gtnewhorizons.angelica.rendering.particles.ParticleQuads;
import com.gtnewhorizons.angelica.rendering.particles.ParticleRenderState;
import com.gtnewhorizons.angelica.rendering.particles.VanillaParticleDescriptors;
import com.gtnewhorizons.angelica.rendering.tesr.TesrLifecycle;
import com.hfstudio.guidenh.guide.internal.scene.GuidebookFakeRenderEnvironment;
import com.hfstudio.guidenh.guide.internal.scene.GuidebookPreviewPlayer;
import com.mitchej123.hodgepodge.mixins.hooks.ClientLeaksCleaningHook;

import codechicken.multipart.TileCache$;
import cpw.mods.fml.common.Optional;
import dev.immersiveportals.classic.ImmersivePortals;
import dev.immersiveportals.classic.api.PortalFace;
import dev.immersiveportals.classic.client.ClientPortals;
import dev.immersiveportals.classic.client.PortalHandoff;
import dev.immersiveportals.classic.client.PortalTileHandoff;
import dev.immersiveportals.classic.client.PortalTravelGui;
import dev.immersiveportals.classic.client.PortalUseFeedback;
import dev.immersiveportals.classic.compat.Mods;
import dev.immersiveportals.classic.compat.PortalMapImages;
import dev.immersiveportals.classic.compat.PortalMapView;
import dev.immersiveportals.classic.compat.SavedNbt;
import dev.immersiveportals.classic.compat.roxy.RoxyComputeStages;
import dev.immersiveportals.classic.compat.roxy.RoxyLodSource;
import dev.immersiveportals.classic.compat.roxy.RoxyResourceHandoff;
import dev.immersiveportals.classic.compat.roxy.RoxyWorldPreparation;
import dev.immersiveportals.classic.config.PortalConfig;
import dev.immersiveportals.classic.core.math.Vec3D;
import dev.immersiveportals.classic.core.plan.LoadPlanner;
import dev.immersiveportals.classic.core.portal.PortalFlags;
import dev.immersiveportals.classic.portal.PortalMenuView;
import dev.immersiveportals.classic.portal.PortalRay;
import gregtech.common.tileentities.machines.multi.nanochip.VacuumConveyorPipeClientStateManager;
import li.cil.oc.common.component.TerminalServer$;
import li.cil.oc.common.component.TerminalServer.TerminalServerCache;
import scala.collection.convert.Wrappers.ConcurrentMapWrapper;
import scala.collection.convert.Wrappers.JConcurrentMapWrapper;

public class DimensionPreparation {

    private static WeakReference<EntityClientPlayerMP> observer = new WeakReference<>(null);
    private static PortalFace entrance;
    private static Vec3D approachEye;
    private static long approachUntil;
    private static double approachDistance;
    private static boolean stationaryNearPortal;
    private int dependency;
    private long resolveAfter;
    private boolean unsupported;
    private boolean atDoorway;
    private int tick;
    private Vec3D lastLanding;

    public void tick(Minecraft client, boolean linked) {
        var player = client.thePlayer;
        if (player == null || client.theWorld == null) return;
        double movementSquared = linked ? player.getDistanceSq(player.prevPosX, player.prevPosY, player.prevPosZ) : 0;
        int mask = movementSquared >= 0.25 ? 1 : 7;
        var landing = linked && PortalHandoff.showActors(player.dimension)
            ? PortalHandoff.destinationPoint(player.dimension)
            : null;
        if ((++tick & mask) != 0 && (!stationaryNearPortal || movementSquared == 0)
            && (landing == null || landing == lastLanding)) {
            if (linked && dependency >= 0 && player == observer.get()) resolveNext(player);
            return;
        }
        stationaryNearPortal = false;
        if (PortalHandoff.firstDimensionFrame(client.theWorld)) return;
        lastLanding = landing;
        boolean terrain = Mods.roxyTerrain();
        if (!linked || !PortalConfig.seamlessTravel
            || !PortalConfig.prepareDimensions
            || !player.isEntityAlive()
            || player.deathTime != 0
            || player.worldObj != client.theWorld) {
            if (terrain) approachTerrain(client, Double.POSITIVE_INFINITY, player.dimension);
            atDoorway = false;
            if (observer.get() != null || entrance != null) reset();
            return;
        }
        var eye = PortalRay.eye(player);
        String here = Integer.toString(player.dimension);
        if (player == observer.get() && crossing(here, eye)) return;
        double nearest = Double.POSITIVE_INFINITY;
        double localDistance = 10;
        int destination = player.dimension;
        PortalFace nearestFace = null;
        PortalFace localFace = null;
        boolean thirdPerson = client.gameSettings.thirdPersonView != 0 && !client.gameSettings.debugCamEnable
            && client.renderViewEntity == player
            && PortalConfig.renderPortals;
        boolean warm = !unsupported && PortalConfig.shaderPortals && Mods.Angelica.isModLoaded();
        boolean map = Mods.JourneyMap.isModLoaded();
        if (!PortalConfig.renderPortals && !warm && !map && !terrain) return;
        var nearby = ClientPortals.nearby(player.dimension, eye, 24);
        var forward = landing == null ? null : nextEntrance(player, eye, nearby, thirdPerson);
        if (warm && !nearby.isEmpty()) warm = shaderPackActive();
        if (warm && nearby.size() > 1) nearby.sort(
            Comparator.comparingDouble(
                face -> face == forward ? -1
                    : face.portal()
                        .distanceTo(eye)));
        for (var face : nearby) {
            var portal = face.portal();
            String target = portal.targetDimension();
            boolean local = here.equals(target);
            if (local && (!thirdPerson || !portal.hasFlag(PortalFlags.VISIBLE))) continue;
            if (!portal.hasFlag(PortalFlags.TELEPORTABLE) || portal.hasFlag(PortalFlags.CLOSING)
                || !portal.faces(eye, 1.0e-4)) continue;
            double distance = portal.distanceTo(eye);
            if (local) {
                if (distance <= localDistance) {
                    localDistance = distance;
                    localFace = face;
                }
                continue;
            }
            if (face == forward || distance < nearest && (forward == null || nearestFace != forward)) {
                nearest = distance;
                nearestFace = face;
                destination = Integer.parseInt(target);
            }
            if (warm) {
                try {
                    if (prepareShaders(target)) break;
                } catch (RuntimeException | LinkageError failure) {
                    unsupported = true;
                    warm = false;
                    ImmersivePortals.LOG.warn("Destination shader preparation unavailable", failure);
                }
            }
        }
        if (nearest <= 24) {
            if (player != observer.get()) {
                reset();
                observer = new WeakReference<>(player);
                atDoorway = false;
            }
            /*
             * Coalesce repeated map copies while waiting at the same entrance. Movement bypasses the poll delay.
             */
            stationaryNearPortal = map && nearest > 1
                && nearest <= 5
                && movementSquared == 0
                && nearestFace == entrance
                && eye.equals(approachEye);
            entrance = nearest <= 12 ? nearestFace : null;
            approachEye = eye;
            approachDistance = nearest;
            approachUntil = System.nanoTime() + 1_500_000_000L;
        } else if (observer.get() != null || entrance != null) reset();
        var approach = localDistance < nearest ? localFace : nearest <= 10 ? nearestFace : null;
        PortalRenderer.approach(forward != null ? forward : approach, eye);
        if (terrain) approachTerrain(client, nearest, destination);
        if (map && nearest <= 24) approachMap(destination, nearestFace, eye, nearest <= 5 && !stationaryNearPortal);
    }

    /*
     * The nearest face just after landing usually leads back. Follow the first opening along the player's motion.
     */
    private static PortalFace nextEntrance(EntityClientPlayerMP player, Vec3D eye, Iterable<PortalFace> faces,
        boolean localViews) {
        var velocity = new Vec3D(player.motionX, player.motionY, player.motionZ);
        double speed = velocity.length();
        if (speed < 1.0e-4) return null;
        var end = eye.addScaled(velocity, Math.min(10, 4 / speed));
        PortalFace first = null;
        double fraction = Double.POSITIVE_INFINITY;
        for (var face : faces) {
            var portal = face.portal();
            if (!portal.hasFlag(PortalFlags.VISIBLE | PortalFlags.TELEPORTABLE) || portal.hasFlag(PortalFlags.CLOSING)
                || !localViews && portal.dimension()
                    .equals(portal.targetDimension()))
                continue;
            double hit = portal.crossingFraction(eye, end, 0);
            if (hit < fraction) {
                fraction = hit;
                first = face;
            }
        }
        return first;
    }

    /**
     * Space class resolution across frames even when Minecraft runs catch-up ticks.
     */
    private void resolveNext(EntityClientPlayerMP player) {
        long now = System.nanoTime();
        if (resolveAfter != 0 && resolveAfter - now > 0 || approachUntil - now <= 0
            || !PortalConfig.prepareDimensions
            || !PortalConfig.seamlessTravel
            || !player.isEntityAlive()
            || player.deathTime != 0
            || PortalHandoff.pending()
            || approachEye == null) return;
        double margin = approachDistance - 1;
        if (!(margin > 0) || player.getDistanceSq(approachEye.x(), approachEye.y(), approachEye.z()) >= margin * margin)
            return;
        try {
            if (resolve(dependency++) == null) dependency = -1;
        } catch (RuntimeException | LinkageError unavailable) {
            ImmersivePortals.LOG.debug("Client dependency unavailable during dimension preparation", unavailable);
        }
        resolveAfter = System.nanoTime() + 50_000_000L;
    }

    /**
     * Resolve one dependency at a time without sampling input or running any world cleanup callbacks.
     */
    private static Class<?> resolve(int step) {
        return switch (step) {
            case 0 -> Mods.GregTech.isVersion("5.09.54.277") ? pipeState() : void.class;
            case 1 -> PortalConfig.reuseChunkSlices && Mods.angelicaRenderer() ? PortalSliceHandoff.rowType()
                : void.class;
            case 2 -> Mods.journeyMapMonitor() ? PortalMapImages.flushType() : void.class;
            case 3 -> PortalTravelGui.snapshotType(false);
            case 4 -> PortalMenuView.class;
            case 5 -> EntitySorter.class;
            case 6, 7 -> Mods.GuideNH.isVersion("1.3.60") ? previewType(step - 6) : void.class;
            case 8 -> Mods.neiClient() ? SavedNbt.class : void.class;
            case 9, 10, 11, 12 -> Mods.roxyTerrain() ? RoxyResourceHandoff.dependency(step - 9) : void.class;
            case 13 -> PortalTravelGui.snapshotType(true);
            case 14 -> PortalUseFeedback.class;
            case 15 -> PortalTerrainPass.translucentType();
            case 16 -> PortalConfig.renderEntities ? PortalActors.bindingsType() : void.class;
            case 17 -> PortalConfig.renderEntities ? PortalTileHandoff.class : void.class;
            case 18 -> PortalConfig.renderEntities ? PortalStaticTile.class : void.class;
            case 19 -> Mods.multipart() ? multipartCache() : void.class;
            case 20 -> Mods.Hodgepodge.isModLoaded() ? unloadHook() : void.class;
            case 21, 22, 23, 24, 25 -> Mods.OpenComputers.isModLoaded() ? computerType(step - 21) : void.class;
            case 26 -> WorldEvent.Unload.class;
            case 27 -> PortalPlayerPose.Cape.class;
            case 28 -> PortalCameraTrace.clearanceType();
            case 29 -> PortalPlayerPose.landingType();
            default -> Mods.angelicaRenderer() ? rendererType(step - 30) : null;
        };
    }

    @Optional.Method(modid = Mods.Id.OPEN_COMPUTERS)
    private static Class<?> computerType(int step) {
        return switch (step) {
            case 0 -> TerminalServer$.class;
            case 1 -> TerminalServerCache.class;
            case 2 -> ConcurrentMapWrapper.class;
            case 3 -> JConcurrentMapWrapper.class;
            default -> CacheBuilder.newBuilder()
                .build()
                .asMap()
                .entrySet()
                .iterator()
                .getClass();
        };
    }

    @Optional.Method(modid = Mods.Id.FORGE_MULTIPART)
    private static Class<?> multipartCache() {
        return TileCache$.class;
    }

    @Optional.Method(modid = Mods.Id.HODGEPODGE)
    private static Class<?> unloadHook() {
        return ClientLeaksCleaningHook.class;
    }

    @Optional.Method(modid = Mods.Id.GREG_TECH)
    private static Class<?> pipeState() {
        return VacuumConveyorPipeClientStateManager.class;
    }

    @Optional.Method(modid = Mods.Id.GUIDE_NH)
    private static Class<?> previewType(int step) {
        return step == 0 ? GuidebookFakeRenderEnvironment.class : GuidebookPreviewPlayer.class;
    }

    @Optional.Method(modid = Mods.Id.ANGELICA)
    private static Class<?> rendererType(int step) {
        return switch (step) {
            case 0 -> TesrLifecycle.class;
            case 1 -> ParticleInstancer.class;
            case 2 -> ParticleCaptureTessellator.class;
            case 3 -> VanillaParticleDescriptors.class;
            case 4 -> ParticleQuads.class;
            case 5 -> EntityFireworkOverlayFX.class;
            case 6 -> ParticleDescriptorRegistry.class;
            case 7 -> ParticleDescriptor.class;
            case 8 -> ParticleParams.class;
            case 9 -> ParticleRenderState.class;
            case 10 -> BopParticleDescriptors.class;
            case 11 -> FFPVertexLighting.class;
            case 12 -> ParticleAlphaCutoff.class;
            case 13 -> ParticleRunSplitter.class;
            case 14 -> ParticleCulling.class;
            case 15 -> DeferredDrawBatcher.class;
            case 16 -> ParticleQuadMesh.class;
            case 17 -> WeatherQuadMesh.class;
            case 18 -> EntityBlockDustFX.class;
            /*
             * Load the built-in particle registry before world unload.
             */
            case 19 -> ParticleDescriptorRegistry.VANILLA.getClass();
            default -> SectionReadiness.dependency(step - 20);
        };
    }

    /**
     * Keep the original entrance deadline if the eye crosses before the respawn packet.
     */
    private static boolean crossing(String dimension, Vec3D eye) {
        var face = entrance;
        if (face == null || approachUntil - System.nanoTime() <= 0) return false;
        var portal = face.portal();
        if (!dimension.equals(portal.dimension()) || portal.hasFlag(PortalFlags.CLOSING)
            || PortalHandoff.denied(portal.id())
            || ClientPortals.face(
                face.group()
                    .id(),
                face.role()) != face)
            return false;
        var pending = PortalHandoff.pendingFace();
        if (pending != null) return pending.equals(portal.id());
        return !portal.faces(eye, 1.0e-4) && portal.distanceTo(eye) <= 4
            && Double.isFinite(portal.surfaceFraction(approachEye, eye));
    }

    @Optional.Method(modid = Mods.Id.ANGELICA)
    private boolean shaderPackActive() {
        try {
            return PortalCompatibility.angelicaOpenGl() && IrisApi.getInstance()
                .isShaderPackInUse();
        } catch (RuntimeException | LinkageError failure) {
            unsupported = true;
            ImmersivePortals.LOG.warn("Destination shader preparation unavailable", failure);
            return false;
        }
    }

    @Optional.Method(modid = Mods.Id.ANGELICA)
    private static boolean prepareShaders(String target) {
        return Shaders.prepare(target);
    }

    @Optional.Method(modid = Mods.Id.ROXY)
    public static void terrainStarted(Minecraft client) {
        var player = client.thePlayer;
        if (!PortalHandoff.transferringView() || player == null
            || player.worldObj != client.theWorld
            || PortalHandoff.awaitingPosition(player.dimension)
            || PortalHandoff.destinationPoint(player.dimension) == null
            || !PortalConfig.prepareDimensions
            || !PortalConfig.seamlessTravel) return;
        var eye = PortalRay.eye(player);
        var next = nextEntrance(player, eye, ClientPortals.nearby(player.dimension, eye, 4), true);
        if (next == null) return;
        int target = Integer.parseInt(
            next.portal()
                .targetDimension());
        if (target != player.dimension) {
            RoxyWorldPreparation.approach(client, target);
            RoxyComputeStages.approachNext();
        }
    }

    @Optional.Method(modid = Mods.Id.ROXY)
    private void approachTerrain(Minecraft client, double nearest, int destination) {
        var player = client.thePlayer;
        boolean close = nearest <= 3;
        if (close && (!atDoorway || player.getDistanceSq(player.prevPosX, player.prevPosY, player.prevPosZ) > 0.0001)) {
            RoxyWorldPreparation.prioritizeTravel();
        }
        RoxyWorldPreparation.approach(client, nearest <= 12 ? destination : player.dimension);
        RoxyComputeStages.approach(nearest <= 12);
        if (nearest <= 12) RoxyLodSource.prepare(client.theWorld, close && !atDoorway);
        atDoorway = close;
    }

    @Optional.Method(modid = Mods.Id.JOURNEY_MAP)
    private static void approachMap(int destination, PortalFace face, Vec3D eye, boolean imminent) {
        PortalMapImages.approach(System.nanoTime(), imminent);
        if (face == null || !Mods.journeyMapMonitor()) return;
        var portal = face.portal();
        PortalMapView.approach(
            destination,
            LoadPlanner.streamingFocus(
                portal,
                portal.warp()
                    .applyPoint(eye)));
    }

    public static void reset() {
        if (Mods.JourneyMap.isModLoaded()) PortalMapImages.reset();
        entrance = null;
        approachEye = null;
        stationaryNearPortal = false;
        observer.clear();
    }

    private static class Shaders {

        private static final Set<Integer> PREPARED = new HashSet<>();
        private static WeakReference<ShaderPack> previous = new WeakReference<>(null);
        private static int load;

        private static boolean prepare(String dimension) {
            int id = Integer.parseInt(dimension);
            String name = ClientPortals.terrain()
                .dimensionName(id);
            if (name.isEmpty()) return false;
            var pack = Iris.getCurrentPack()
                .orElse(null);
            if (pack == null) return false;
            int current = Mods.angelicaRenderer() ? Iris.getShaderPackLoadId() : 0;
            if (pack != previous.get() || current != load) {
                previous = new WeakReference<>(pack);
                load = current;
                PREPARED.clear();
                PREPARED.add(Iris.getCurrentDimensionId());
            }
            if (!PREPARED.add(id)) return false;
            // ProgramSet owns a mutable LRU. Resolve it on the client thread and let Angelica dispatch transforms.
            try {
                var programs = PortalShaderProgram.resolve(pack, name, id);
                if (programs != null) {
                    DeferredWorldRenderingPipeline.warmupTransforms(programs, TerrainVertexFormats.forShaders());
                    ImmersivePortals.LOG.debug("Queued Angelica shader transforms for {}", name);
                }
            } catch (RuntimeException failure) {
                // This destination has already consumed its turn. The next tick can warm another dimension.
                ImmersivePortals.LOG.warn("Unable to prepare destination shaders for {}", name, failure);
            }
            return true;
        }
    }
}
