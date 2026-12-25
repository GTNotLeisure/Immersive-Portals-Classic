package dev.immersiveportals.classic.net;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.server.MinecraftServer;
import net.minecraftforge.common.MinecraftForge;

import cpw.mods.fml.common.network.NetworkRegistry;
import cpw.mods.fml.common.network.simpleimpl.IMessage;
import cpw.mods.fml.common.network.simpleimpl.SimpleNetworkWrapper;
import cpw.mods.fml.relauncher.Side;
import dev.immersiveportals.classic.ImmersivePortals;
import dev.immersiveportals.classic.api.remote.RemoteCalls;
import dev.immersiveportals.classic.compat.MachineMenus;
import dev.immersiveportals.classic.compat.Mods;
import dev.immersiveportals.classic.compat.WaystoneMenu;
import dev.immersiveportals.classic.editor.EditorAccess;
import dev.immersiveportals.classic.editor.EditorMessage;
import dev.immersiveportals.classic.frameless.DoorEffect;
import dev.immersiveportals.classic.frameless.DoorReply;
import dev.immersiveportals.classic.frameless.DoorRequest;
import dev.immersiveportals.classic.rpc.RpcMessage;
import dev.immersiveportals.classic.server.PortalBlockFeedback;
import dev.immersiveportals.classic.server.PortalInteraction;
import dev.immersiveportals.classic.server.PortalMining;
import dev.immersiveportals.classic.server.PortalNeighbors;
import dev.immersiveportals.classic.server.PortalSigns;
import dev.immersiveportals.classic.server.PortalStreaming;
import dev.immersiveportals.classic.travel.EntityArrivalMessage;
import dev.immersiveportals.classic.travel.EntityArrivalMessage.MotionBatch;
import dev.immersiveportals.classic.travel.TravelDeniedMessage;
import dev.immersiveportals.classic.travel.TravelMessage;

public class PortalNetwork {

    private static final int MAX_REQUESTS = 12;
    private static final Map<EntityPlayerMP, Requests> QUEUE = new IdentityHashMap<>();
    private static SimpleNetworkWrapper channel;

    private static class Requests {

        private final List<Runnable> inputs = new ArrayList<>();
        private Runnable harvest;

        private void process(EntityPlayerMP player) {
            var handler = player.playerNetServerHandler;
            if (handler == null || handler.netManager == null) return;
            if (harvest != null) inputs.add(harvest);
            for (var request : inputs) {
                if (handler != player.playerNetServerHandler || handler.playerEntity != player
                    || !handler.netManager.isChannelOpen()) return;
                try {
                    request.run();
                } catch (RuntimeException | LinkageError ex) {
                    ImmersivePortals.LOG.warn("Rejected portal request from {}", player.getUniqueID(), ex);
                }
            }
        }
    }

    private PortalNetwork() {}

    public static void register() {
        MinecraftForge.EVENT_BUS.register(new PortalInteraction());
        MinecraftForge.EVENT_BUS.register(new PortalBlockFeedback());
        channel = NetworkRegistry.INSTANCE.newSimpleChannel(ImmersivePortals.MOD_ID);
        channel.registerMessage(GroupMessage.Handler.class, GroupMessage.class, 0, Side.CLIENT);
        channel.registerMessage(TerrainMessage.Handler.class, TerrainMessage.class, 1, Side.CLIENT);
        channel.registerMessage(SceneMessage.Handler.class, SceneMessage.class, 2, Side.CLIENT);
        channel.registerMessage(StatsMessage.Handler.class, StatsMessage.class, 3, Side.CLIENT);
        channel.registerMessage(TravelMessage.Handler.class, TravelMessage.class, 4, Side.CLIENT);
        channel.registerMessage(EditorMessage.Handler.class, EditorMessage.class, 5, Side.SERVER);
        channel.registerMessage(UseMessage.Handler.class, UseMessage.class, 6, Side.SERVER);
        channel.registerMessage(RpcMessage.ToClient.Handler.class, RpcMessage.ToClient.class, 7, Side.CLIENT);
        channel.registerMessage(RpcMessage.ToServer.Handler.class, RpcMessage.ToServer.class, 8, Side.SERVER);
        channel.registerMessage(MiningMessage.Handler.class, MiningMessage.class, 9, Side.CLIENT);
        channel.registerMessage(EntityArrivalMessage.Handler.class, EntityArrivalMessage.class, 10, Side.CLIENT);
        channel.registerMessage(TravelDeniedMessage.Handler.class, TravelDeniedMessage.class, 11, Side.CLIENT);
        channel.registerMessage(BlockEffectMessage.Handler.class, BlockEffectMessage.class, 12, Side.CLIENT);
        channel.registerMessage(InspectRequest.Handler.class, InspectRequest.class, 13, Side.SERVER);
        channel.registerMessage(InspectReply.Handler.class, InspectReply.class, 14, Side.CLIENT);
        channel.registerMessage(TileMenuMessage.Handler.class, TileMenuMessage.class, 15, Side.CLIENT);
        channel.registerMessage(TileMenuAction.Handler.class, TileMenuAction.class, 16, Side.SERVER);
        channel.registerMessage(BlastMessage.Handler.class, BlastMessage.class, 18, Side.CLIENT);
        channel.registerMessage(DoorRequest.Handler.class, DoorRequest.class, 19, Side.SERVER);
        channel.registerMessage(DoorReply.Handler.class, DoorReply.class, 20, Side.CLIENT);
        channel.registerMessage(DoorEffect.Handler.class, DoorEffect.class, 21, Side.CLIENT);
        channel.registerMessage(ModMenuMessage.Handler.class, ModMenuMessage.class, 22, Side.CLIENT);
        channel.registerMessage(SceneEffectMessage.Handler.class, SceneEffectMessage.class, 23, Side.CLIENT);
        channel.registerMessage(TileEventMessage.Handler.class, TileEventMessage.class, 24, Side.CLIENT);
        channel.registerMessage(SceneSoundMessage.Handler.class, SceneSoundMessage.class, 25, Side.CLIENT);
        channel.registerMessage(
            MenuWidgetMessage.ToClient.Handler.class,
            MenuWidgetMessage.ToClient.class,
            26,
            Side.CLIENT);
        channel.registerMessage(
            MenuWidgetMessage.ToServer.Handler.class,
            MenuWidgetMessage.ToServer.class,
            27,
            Side.SERVER);
        channel.registerMessage(MotionBatch.Handler.class, MotionBatch.class, 28, Side.CLIENT);
        channel.registerMessage(UseReply.Handler.class, UseReply.class, 29, Side.CLIENT);
        channel.registerMessage(EntityMenuMessage.Handler.class, EntityMenuMessage.class, 30, Side.CLIENT);
        RemoteCalls.register(EditorAccess.class);
        RemoteCalls.register(PortalSigns.class);
        if (Mods.waystones()) RemoteCalls.register(WaystoneMenu.class);
        RemoteCalls.register(PortalStreaming.class);
        MachineMenus.register();
        PortalNeighbors.register();
    }

    public static void send(IMessage packet, EntityPlayerMP player) {
        channel.sendTo(packet, player);
    }

    public static void sendToServer(IMessage packet) {
        channel.sendToServer(packet);
    }

    public static void enqueue(EntityPlayerMP player, Runnable action) {
        synchronized (QUEUE) {
            var requests = QUEUE.computeIfAbsent(player, ignored -> new Requests());
            if (requests.inputs.size() < MAX_REQUESTS) requests.inputs.add(action);
        }
    }

    /*
     * Reserve one server-owned continuation per player outside the inbound packet budget.
     */
    public static void deferHarvest(EntityPlayerMP player, Runnable action) {
        synchronized (QUEUE) {
            var requests = QUEUE.computeIfAbsent(player, ignored -> new Requests());
            if (requests.harvest == null) requests.harvest = action;
        }
    }

    public static void process() {
        PortalMining.expire(
            MinecraftServer.getServer()
                .getTickCounter());
        Map<EntityPlayerMP, Requests> pending;
        synchronized (QUEUE) {
            if (QUEUE.isEmpty()) return;
            pending = new IdentityHashMap<>(QUEUE);
            QUEUE.clear();
        }
        pending.forEach((player, requests) -> requests.process(player));
    }

    public static void forget(EntityPlayerMP player) {
        synchronized (QUEUE) {
            QUEUE.remove(player);
        }
    }

    public static void reset() {
        synchronized (QUEUE) {
            QUEUE.clear();
        }
    }
}
