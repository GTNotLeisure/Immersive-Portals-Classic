package dev.immersiveportals.classic.compat;

import java.lang.ref.WeakReference;
import java.util.UUID;

import net.minecraft.client.Minecraft;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.DimensionManager;

import cpw.mods.fml.common.Optional;
import dev.immersiveportals.classic.ImmersivePortals;
import dev.immersiveportals.classic.client.PortalHandoff;
import dev.immersiveportals.classic.config.PortalConfig;
import dev.immersiveportals.classic.core.math.Vec3D;
import dev.immersiveportals.classic.travel.TravelMessage;
import journeymap.client.JourneymapClient;
import journeymap.client.task.main.MappingMonitorTask;

public class PortalMapView {

    private static WeakReference<MappingMonitorTask> monitor = new WeakReference<>(null);
    private static final long SESSION_NANOS = 5_000_000_000L;
    private static volatile Mapping active;
    private static boolean resuming;
    private static boolean disabled;
    private static boolean preparationDisabled;

    private PortalMapView() {}

    private record Mapping(WeakReference<MinecraftServer> server, UUID owner, int dimension, long observed) {

        private boolean unrelated(WorldServer world) {
            var instance = ImmersivePortals.instance;
            if (instance == null || !instance.streaming()
                .onServerThread()
                || System.nanoTime() - observed > SESSION_NANOS
                || world.provider.dimensionId == dimension) return false;
            var running = server.get();
            if (running == null || world.func_73046_m() != running
                || DimensionManager.getWorld(world.provider.dimensionId) != world
                || !running.isServerRunning()
                || running.isServerStopped()
                || running.getConfigurationManager() == null) return false;
            for (var player : running.getConfigurationManager().playerEntityList) {
                if (!owner.equals(player.getUniqueID())) continue;
                var handler = player.playerNetServerHandler;
                return handler != null && handler.playerEntity == player
                    && handler.netManager.isLocalChannel()
                    && handler.netManager.isChannelOpen()
                    && player.isEntityAlive()
                    && player.dimension == dimension
                    && player.worldObj instanceof WorldServer current
                    && current.func_73046_m() == running
                    && current.provider.dimensionId == dimension
                    && DimensionManager.getWorld(dimension) == current
                    && active == this;
            }
            return false;
        }
    }

    @Optional.Method(modid = Mods.Id.JOURNEY_MAP)
    public static void mapped(Minecraft client, JourneymapClient map, int dimension) {
        if (!client.func_152345_ab()) return;
        var player = client.thePlayer;
        if (!PortalConfig.seamlessTravel || !PortalConfig.prepareDimensions
            || !client.isIntegratedServerRunning()
            || client.getIntegratedServer() == null
            || client.theWorld == null
            || player == null
            || !player.isEntityAlive()
            || player.worldObj != client.theWorld
            || dimension != player.dimension
            || dimension != client.theWorld.provider.dimensionId
            || client.getNetHandler() == null
            || !client.getNetHandler()
                .getNetworkManager()
                .isChannelOpen()
            || !map.isInitialized()
            || !map.isMapping()) {
            stopped();
            return;
        }
        active = new Mapping(
            new WeakReference<>(client.getIntegratedServer()),
            player.getUniqueID(),
            dimension,
            System.nanoTime());
    }

    public static void stopped() {
        active = null;
    }

    @Optional.Method(modid = Mods.Id.JOURNEY_MAP)
    public static boolean begin(MappingMonitorTask task) {
        if (monitor.get() != task) monitor = new WeakReference<>(task);
        PortalMapTiles.tick();
        boolean previous = resuming;
        resuming = PortalConfig.prepareDimensions && PortalConfig.seamlessTravel && PortalHandoff.changingDimension();
        return previous;
    }

    public static void end(boolean previous) {
        resuming = previous;
    }

    public static boolean resuming() {
        return resuming;
    }

    public static boolean startFlush() {
        if (!Minecraft.getMinecraft()
            .func_152345_ab() || !PortalConfig.prepareDimensions
            || !PortalConfig.seamlessTravel
            || !PortalHandoff.changingDimension()) return false;
        return PortalMapImages.startFlush();
    }

    public static void endFlush() {
        PortalMapImages.endFlush();
    }

    public static boolean flushing() {
        return PortalMapImages.flushing() || PortalMapTiles.active() || PortalMapImages.saving();
    }

    public static void disconnect() {
        monitor.clear();
        stopped();
        disabled = false;
        preparationDisabled = false;
        PortalMapTiles.clear();
    }

    /**
     * JourneyMap also receives unloads for integrated server dimensions the client never visited.
     */
    public static boolean leavingOtherWorld(World unloading) {
        if (unloading == null) return false;
        if (!unloading.isRemote) {
            var mapping = active;
            return mapping != null && unloading instanceof WorldServer server && mapping.unrelated(server);
        }
        stopped();
        var client = Minecraft.getMinecraft();
        if (!client.func_152345_ab()) return false;
        var message = client.getNetHandler() instanceof TravelMessage.Receiver travel ? travel.ipclassic$portalRespawn()
            : null;
        if (message == null || !message.seamless()
            || message.source() != unloading.provider.dimensionId
            || !PortalHandoff.changingDimension()
            || PortalHandoff.destinationPoint(message.destination()) == null) {
            PortalMapImages.disconnect();
        }
        return false;
    }

    @Optional.Method(modid = Mods.Id.JOURNEY_MAP)
    public static void approach(int dimension, Vec3D exit) {
        if (preparationDisabled || !PortalConfig.prepareDimensions
            || !PortalConfig.seamlessTravel
            || resuming
            || exit == null
            || !exit.isFinite()) return;
        try {
            var client = Minecraft.getMinecraft();
            var map = JourneymapClient.getInstance();
            if (!client.func_152345_ab() || client.theWorld == null
                || client.thePlayer == null
                || client.getNetHandler() == null
                || dimension == client.thePlayer.dimension
                || map == null
                || !map.isInitialized()
                || !map.isMapping()) return;
            PortalMapTiles.prepare(client, map, dimension, exit);
        } catch (RuntimeException | LinkageError failure) {
            preparationDisabled = true;
            ImmersivePortals.LOG.warn("JourneyMap will load destination regions on arrival", failure);
        }
    }

    @Optional.Method(modid = Mods.Id.JOURNEY_MAP)
    public static void arrive(Minecraft client) {
        var task = monitor.get();
        if (disabled || task == null
            || !PortalConfig.prepareDimensions
            || !PortalConfig.seamlessTravel
            || resuming
            || client.thePlayer == null
            || client.theWorld == null
            || client.getNetHandler() == null
            || !client.func_152345_ab()
            || !client.thePlayer.isEntityAlive()
            || client.theWorld != client.thePlayer.worldObj
            || client.thePlayer.sendQueue != client.getNetHandler()
            || client.theWorld.provider.dimensionId != client.thePlayer.dimension) return;
        var player = client.thePlayer;
        var point = PortalHandoff.destinationPoint(player.dimension);
        if (point == null || PortalHandoff.awaitingPosition(player.dimension)
            && !point.approxEquals(new Vec3D(player.posX, player.boundingBox.minY, player.posZ), .001)) return;
        try {
            var map = JourneymapClient.getInstance();
            if (map == null || !map.isInitialized()) return;
            if (!map.isMapping()) task.perform(client, map);
        } catch (RuntimeException | LinkageError failure) {
            stopped();
            disabled = true;
            ImmersivePortals.LOG.warn("JourneyMap will resume on its usual tick", failure);
        }
    }
}
