package dev.immersiveportals.classic.client;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

import net.minecraft.client.Minecraft;
import net.minecraft.client.audio.ISound;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.client.event.sound.PlaySoundEvent17;

import cpw.mods.fml.common.Optional;
import cpw.mods.fml.common.eventhandler.EventPriority;
import cpw.mods.fml.common.eventhandler.SubscribeEvent;
import cpw.mods.fml.common.gameevent.TickEvent;
import cpw.mods.fml.common.network.FMLNetworkEvent;
import cpw.mods.fml.common.network.simpleimpl.MessageContext;
import dev.immersiveportals.classic.ImmersivePortals;
import dev.immersiveportals.classic.api.PortalFace;
import dev.immersiveportals.classic.api.PortalGroup;
import dev.immersiveportals.classic.api.PortalStats;
import dev.immersiveportals.classic.client.render.DimensionPreparation;
import dev.immersiveportals.classic.client.render.FormationEffects;
import dev.immersiveportals.classic.client.render.ParticleTransit;
import dev.immersiveportals.classic.client.render.PortalBlockAtlas;
import dev.immersiveportals.classic.client.render.PortalBlockEffects;
import dev.immersiveportals.classic.client.render.PortalCameraTrace;
import dev.immersiveportals.classic.client.render.PortalRenderer;
import dev.immersiveportals.classic.client.render.PortalShaderView;
import dev.immersiveportals.classic.compat.Mods;
import dev.immersiveportals.classic.compat.PortalMapImages;
import dev.immersiveportals.classic.compat.PortalMapTiles;
import dev.immersiveportals.classic.compat.SGCraftPortals;
import dev.immersiveportals.classic.compat.roxy.RoxyResourceHandoff;
import dev.immersiveportals.classic.compat.roxy.RoxyWorldPreparation;
import dev.immersiveportals.classic.core.geom.FramelessShape;
import dev.immersiveportals.classic.core.math.Vec3D;
import dev.immersiveportals.classic.core.plan.PortalSource;
import dev.immersiveportals.classic.core.portal.GroupRole;
import dev.immersiveportals.classic.core.portal.PortalFlags;
import dev.immersiveportals.classic.editor.EditorAccess;
import dev.immersiveportals.classic.frameless.DoorEffect;
import dev.immersiveportals.classic.frameless.DoorEndpoint;
import dev.immersiveportals.classic.net.SectionData;
import dev.immersiveportals.classic.portal.PortalIndex;
import dev.immersiveportals.classic.travel.TravelMessage;

public class ClientPortals {

    private static final PortalIndex INDEX = new PortalIndex();
    private static final RemoteTerrain TERRAIN = new RemoteTerrain();
    private static final Map<UUID, Long> SPAWN_TIMES = new HashMap<>();
    private static final ResourceLocation TRAVEL_SOUND = new ResourceLocation("portal.travel");
    private final DimensionPreparation preparation = new DimensionPreparation();
    private static PortalStats stats = PortalStats.EMPTY;

    /**
     * Returns a smooth 0..1 cubic ease-out spawn reveal factor for newly appeared portals.
     */
    public static double spawnReveal(UUID portalId) {
        Long born = SPAWN_TIMES.get(portalId);
        if (born == null) return 1.0;
        double elapsed = (System.nanoTime() - born) * 1e-9;
        if (elapsed >= 0.32) {
            SPAWN_TIMES.remove(portalId);
            return 1.0;
        }
        if (elapsed <= 0) return 0.05;
        double t = elapsed / 0.32;
        return 0.05 + 0.95 * (1.0 - Math.pow(1.0 - t, 3));
    }

    public static void enqueue(MessageContext context, Runnable work) {
        var client = Minecraft.getMinecraft();
        var connection = context.netHandler;
        client.func_152344_a(() -> {
            if (client.getNetHandler() != connection) return;
            try {
                work.run();
            } catch (RuntimeException ex) {
                ImmersivePortals.LOG.warn("Unable to apply portal update", ex);
            }
        });
    }

    public static PortalSource source() {
        return INDEX;
    }

    public static List<PortalIndex.WeatherFace> weather(int dimension) {
        return INDEX.weather(dimension);
    }

    public static List<PortalIndex.WeatherFace> weather(int dimension, int x, int z) {
        return INDEX.weather(dimension, x, z);
    }

    public static PortalFace attached(UUID surface) {
        return INDEX.attached(surface);
    }

    public static PortalFace face(UUID group, GroupRole role) {
        return INDEX.face(group, role);
    }

    public static List<PortalFace> nearby(int dimension, Vec3D center, double radius) {
        return INDEX.nearby(dimension, center, radius);
    }

    public static RemoteTerrain terrain() {
        return TERRAIN;
    }

    public static PortalStats stats() {
        return stats;
    }

    private static boolean sameView(PortalGroup before, PortalGroup after) {
        if (after == null || before.dimension() != after.dimension()) return false;
        var a = before.primary();
        var b = after.primary();
        /*
         * Closing the travel path can precede removal of its visible surface.
         */
        if (b.hasFlag(PortalFlags.CLOSING) && !a.hasFlag(PortalFlags.CLOSING)) return false;
        int flags = PortalFlags.VISIBLE | PortalFlags.MIRROR | PortalFlags.PLAYER_SPECIFIC | PortalFlags.FRAME_BOUND;
        return ((a.flags() ^ b.flags()) & flags) == 0 && Objects.equals(a.owner(), b.owner())
            && a.origin()
                .equals(b.origin())
            && a.orientation()
                .equals(b.orientation())
            && a.shape()
                .equals(b.shape())
            && a.targetDimension()
                .equals(b.targetDimension())
            && a.exitOrigin()
                .equals(b.exitOrigin())
            && a.rotation()
                .equals(b.rotation())
            && a.scale() == b.scale();
    }

    private static boolean retained(PortalFace member, PortalGroup next) {
        var portal = member.portal();
        boolean rotated = !portal.hasFlag(PortalFlags.MIRROR)
            && portal.hasFlag(PortalFlags.FLIP_BACKFACE) != next.primary()
                .hasFlag(PortalFlags.FLIP_BACKFACE);
        if (portal.curved() && (member.group()
            .twoSided() != next.twoSided() || next.twoSided() && rotated)) return false;
        return switch (member.role()) {
            case PRIMARY -> true;
            case BACKFACE -> next.twoSided() && !rotated;
            case REVERSE -> next.twoWay();
            case REVERSE_BACKFACE -> next.twoWay() && next.twoSided() && !rotated;
        };
    }

    public static void update(UUID id, PortalGroup group) {
        var previous = INDEX.find(id);
        if (previous != null) {
            if (previous.equals(group)) return;
            DoorControls.portalChanged(id);
            boolean unchanged = sameView(previous, group);
            // A nested sample depends on every face in its path. Keep unrelated views, including
            // other groups that independently saw the same destination section.
            for (var role : GroupRole.values()) {
                var member = INDEX.face(id, role);
                if (member == null || unchanged && retained(member, group)) continue;
                SPAWN_TIMES.remove(
                    member.portal()
                        .id());
                var face = member.portal()
                    .id();
                TERRAIN.distant()
                    .revoke(face);
                PortalHandoff.revoke(face);
            }
        }
        if (group == null) {
            if (previous != null) {
                var spec = previous.primary();
                if (spec.shape() instanceof FramelessShape) {
                    var endpoint = DoorEndpoint.from(previous, false);
                    if (endpoint != null) {
                        FormationEffects.receive(
                            new DoorEffect.Event(
                                DoorEffect.Phase.CLOSE,
                                endpoint.id(),
                                endpoint.site(),
                                endpoint.settings(),
                                endpoint.centered(),
                                null));
                    }
                }
            }
            INDEX.remove(id);
            SPAWN_TIMES.remove(id);
        } else {
            boolean fresh = previous == null;
            INDEX.put(group);
            DoorControls.portalChanged(id);
            if (fresh) {
                long now = System.nanoTime();
                for (var role : GroupRole.values()) {
                    var member = INDEX.face(id, role);
                    if (member != null) SPAWN_TIMES.put(
                        member.portal()
                            .id(),
                        now);
                }
            }
        }
        if (previous != null && previous.attached() || group != null && group.attached()) {
            SGCraftPortals.transition(id, group);
        }
        ParticleTransit.invalidate(
            !INDEX.groups()
                .isEmpty());
    }

    public static void updateStats(PortalStats value) {
        stats = value;
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public void travelSound(PlaySoundEvent17 event) {
        if (TRAVEL_SOUND.equals(event.sound.getPositionedSoundLocation())
            && event.sound.getAttenuationType() == ISound.AttenuationType.NONE
            && Minecraft.getMinecraft()
                .getNetHandler() instanceof TravelMessage.Receiver receiver
            && receiver.ipclassic$portalRespawn() != null) event.result = null;
    }

    @SubscribeEvent
    public void tick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        var client = Minecraft.getMinecraft();
        if (client.isGamePaused()) return;
        PortalHandoff.tick(client);
        PortalBlockEffects.tick(client);
        TERRAIN.tick();
        ActorMotion.tick();
        boolean linked = !INDEX.groups()
            .isEmpty();
        if (linked) PortalParticles.tick(client);
        preparation.tick(client, linked);
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public void finishFrame(TickEvent.RenderTickEvent event) {
        if (event.phase == TickEvent.Phase.END) PortalHandoff.finishFrame(Minecraft.getMinecraft());
    }

    @SubscribeEvent(priority = EventPriority.LOW)
    @Optional.Method(modid = Mods.Id.JOURNEY_MAP)
    public void prepareMap(TickEvent.RenderTickEvent event) {
        if (event.phase == TickEvent.Phase.END && Mods.journeyMapMonitor()) PortalMapTiles.upload();
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    @Optional.Method(modid = Mods.Id.ROXY)
    public void finishTerrain(TickEvent.ClientTickEvent event) {
        if (event.phase == TickEvent.Phase.END && Mods.roxyTerrain()) RoxyResourceHandoff.endTick();
    }

    @Optional.Method(modid = Mods.Id.ANGELICA)
    private static void cancelShaderTransfer() {
        PortalShaderView.cancelTransfer();
    }

    @Optional.Method(modid = Mods.Id.ROXY)
    private static void disconnectTerrain() {
        RoxyWorldPreparation.disconnect();
    }

    @SubscribeEvent
    public void disconnect(FMLNetworkEvent.ClientDisconnectionFromServerEvent event) {
        var client = Minecraft.getMinecraft();
        client.func_152344_a(() -> {
            if (client.getNetHandler() != null && client.getNetHandler() != event.handler) return;
            INDEX.clear();
            ParticleTransit.invalidate(false);
            SPAWN_TIMES.clear();
            SGCraftPortals.clearTransitions();
            PortalHandoff.reset();
            PortalHandoff.clearTimings();
            PortalCameraTrace.resetTurn();
            PortalRenderer.disconnect();
            if (Mods.Angelica.isModLoaded()) cancelShaderTransfer();
            PortalBlockAtlas.invalidate();
            PortalBlockEffects.clear();
            PortalTargeting.clear();
            DoorControls.clear();
            EditorAccess.disconnect();
            DimensionPreparation.reset();
            if (Mods.JourneyMap.isModLoaded()) PortalMapImages.disconnect();
            if (Mods.roxyTerrain()) disconnectTerrain();
            ActorMotion.clear();
            TERRAIN.clear();
            SectionData.releaseDecoder();
            stats = PortalStats.EMPTY;
        });
    }
}
