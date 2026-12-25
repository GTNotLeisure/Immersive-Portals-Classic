package dev.immersiveportals.classic.editor;

import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;

import net.minecraft.client.Minecraft;
import net.minecraft.entity.player.EntityPlayerMP;

import cpw.mods.fml.relauncher.Side;
import cpw.mods.fml.relauncher.SideOnly;
import dev.immersiveportals.classic.api.PortalRegistry;
import dev.immersiveportals.classic.api.PortalStats;
import dev.immersiveportals.classic.api.remote.RemoteCalls;
import dev.immersiveportals.classic.api.remote.RemoteEntry;
import dev.immersiveportals.classic.api.remote.RemoteSide;
import dev.immersiveportals.classic.client.ClientPortals;
import dev.immersiveportals.classic.frameless.DoorTool;
import dev.immersiveportals.classic.net.PortalNetwork;
import dev.immersiveportals.classic.net.StatsMessage;

public class EditorAccess {

    private static final String QUERY = "ipclassic:editor/query";
    private static final String REPLY = "ipclassic:editor/reply";
    private static final Map<EntityPlayerMP, Session> SESSIONS = new WeakHashMap<>();
    private static Boolean permitted;

    private EditorAccess() {}

    private static class Session {

        private Boolean tools;
        private int checked = Integer.MIN_VALUE;
    }

    public static void forget(EntityPlayerMP player) {
        SESSIONS.remove(player);
    }

    public static void clear() {
        SESSIONS.clear();
    }

    public static void publish(EntityPlayerMP player, PortalRegistry registry, StatsMessage update) {
        var session = SESSIONS.computeIfAbsent(player, ignored -> new Session());
        boolean allowed = registry.canEdit(player, null);
        if (session.tools == null || session.tools != allowed) {
            boolean revoked = Boolean.TRUE.equals(session.tools);
            session.tools = allowed;
            RemoteCalls.callClient(player, REPLY, 0L, allowed, false);
            if (revoked) PortalNetwork.send(new StatsMessage(PortalStats.EMPTY), player);
            if (allowed && update == null) update = new StatsMessage(PortalStats.stats());
        }
        if (allowed && update != null) PortalNetwork.send(update, player);
    }

    @RemoteEntry(value = RemoteSide.SERVER, name = QUERY)
    public static void check(EntityPlayerMP player, long request, int slot, UUID id, int version) {
        if (request == 0 || id == null
            || !player.isEntityAlive()
            || player.inventory.currentItem != slot
            || !DoorTool.isTuner(player.getHeldItem())) return;
        var session = SESSIONS.computeIfAbsent(player, ignored -> new Session());
        if (session.checked == player.ticksExisted) return;
        session.checked = player.ticksExisted;
        var registry = PortalRegistry.get(player.worldObj);
        publish(player, registry, null);
        boolean editable = false;
        if (session.tools) {
            var group = registry.find(id);
            if (group != null && registry.canEdit(player, group)
                && group.visibleTo(player.getUniqueID())
                && EditorMessage.version(group) == version) {
                var nearby = registry.nearby(player.dimension, PortalAnchor.eye(player), PortalAnchor.RANGE);
                var selected = PortalAnchor.select(player, nearby, false);
                editable = selected != null && selected.group() == group;
            }
        }
        RemoteCalls.callClient(player, REPLY, request, session.tools, editable);
    }

    @SideOnly(Side.CLIENT)
    @RemoteEntry(value = RemoteSide.CLIENT, name = REPLY)
    public static void receive(long request, boolean tools, boolean editable) {
        var screen = Minecraft.getMinecraft().currentScreen;
        if (request == 0) {
            permitted = tools;
            if (!tools) ClientPortals.updateStats(PortalStats.EMPTY);
        }
        if (screen instanceof EditorScreen editor) editor.access(request, editable);
        else if (screen instanceof TunerHudScreen) TunerHudPanel.access(request, editable);
    }

    @SideOnly(Side.CLIENT)
    public static void query(long request, int slot, UUID id, int version) {
        RemoteCalls.callServer(QUERY, request, slot, id, version);
    }

    @SideOnly(Side.CLIENT)
    public static boolean supported() {
        return permitted != null;
    }

    @SideOnly(Side.CLIENT)
    public static boolean allowed() {
        return !Boolean.FALSE.equals(permitted);
    }

    @SideOnly(Side.CLIENT)
    public static void disconnect() {
        permitted = null;
    }
}
