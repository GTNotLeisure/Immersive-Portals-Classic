// Adapted for Minecraft 1.7.10 from Immersive Portals Reforged. See META-INF/NOTICE.
package dev.immersiveportals.classic.api.remote;

import java.util.Objects;

import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.server.MinecraftServer;

import cpw.mods.fml.common.network.simpleimpl.IMessage;
import dev.immersiveportals.classic.net.PortalNetwork;
import dev.immersiveportals.classic.rpc.RpcEntries;
import dev.immersiveportals.classic.rpc.RpcMessage;

public class RemoteCalls {

    private RemoteCalls() {}

    /**
     * Registers only the annotated methods declared directly on this public class.
     */
    public static void register(Class<?> entries) {
        RpcEntries.register(entries);
    }

    public static boolean callClient(EntityPlayerMP player, String target, Object... args) {
        if (!connected(player)) return false;
        PortalNetwork.send(new RpcMessage.ToClient(target, args), player);
        return true;
    }

    public static int callClients(Iterable<? extends EntityPlayerMP> players, String target, Object... args) {
        IMessage packet = null;
        int sent = 0;
        for (var player : players) {
            if (!connected(player)) continue;
            if (packet == null) packet = new RpcMessage.ToClient(target, args);
            PortalNetwork.send(packet, player);
            sent++;
        }
        return sent;
    }

    private static boolean connected(EntityPlayerMP player) {
        var connection = player.playerNetServerHandler;
        return connection != null && connection.playerEntity == player
            && connection.netManager != null
            && connection.netManager.isChannelOpen();
    }

    public static IMessage clientCallPacket(MinecraftServer server, String target, Object... args) {
        Objects.requireNonNull(server, "server");
        return new RpcMessage.ToClient(target, args);
    }

    /**
     * The server supplies the player argument from the connection. Send only the remaining values.
     */
    public static void callServer(String target, Object... args) {
        PortalNetwork.sendToServer(serverCallPacket(target, args));
    }

    public static IMessage serverCallPacket(String target, Object... args) {
        return new RpcMessage.ToServer(target, args);
    }
}
