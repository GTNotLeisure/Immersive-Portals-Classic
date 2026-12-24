package dev.immersiveportals.classic.client.render;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import net.minecraft.client.Minecraft;
import net.minecraft.util.MathHelper;

import dev.immersiveportals.classic.api.PortalFace;
import dev.immersiveportals.classic.api.remote.RemoteCalls;
import dev.immersiveportals.classic.client.ClientPortals;
import dev.immersiveportals.classic.client.PortalHandoff;
import dev.immersiveportals.classic.config.PortalConfig;
import dev.immersiveportals.classic.core.math.Vec3D;
import dev.immersiveportals.classic.core.portal.GroupRole;
import dev.immersiveportals.classic.core.portal.PortalFlags;
import dev.immersiveportals.classic.core.portal.PortalGroupLayout;
import dev.immersiveportals.classic.core.portal.PortalSnapshot;
import dev.immersiveportals.classic.net.SceneMessage.Atmosphere;
import dev.immersiveportals.classic.portal.LoadedRay;
import dev.immersiveportals.classic.portal.PortalRay;
import dev.immersiveportals.classic.server.PortalStreaming;
import dev.immersiveportals.classic.travel.TravelMessage;

public class PortalCameraExit {

    private static PortalCameraExit current;
    private final PortalFace entrance;
    private final PortalFace exit;
    private final UUID viewer;
    private final int perspective;
    private final int destination;
    private final Atmosphere sky;
    private Vec3D requestedEye;
    private int refresh;
    private boolean observing;

    private PortalCameraExit(PortalFace entrance, UUID viewer, int perspective, int destination, Atmosphere sky) {
        this.entrance = entrance;
        this.viewer = viewer;
        this.perspective = perspective;
        this.destination = destination;
        this.sky = sky;
        var group = entrance.group();
        var role = entrance.role() == GroupRole.PRIMARY ? GroupRole.REVERSE : GroupRole.REVERSE_BACKFACE;
        var reverse = entrance.portal()
            .reverse(PortalGroupLayout.memberId(group.id(), role));
        exit = new PortalFace(group, role, reverse);
    }

    public static void prepare(Minecraft client, TravelMessage message) {
        reset();
        int view = client.gameSettings.thirdPersonView;
        var player = client.thePlayer;
        if (view == 0 || !message.seamless()
            || message.face() == null
            || !enabled(client)
            || player == null
            || player != client.renderViewEntity
            || client.theWorld == null
            || player.worldObj != client.theWorld
            || player.dimension != message.source()
            || player.isPlayerSleeping()
            || player.isDead) return;
        for (var face : ClientPortals.nearby(player.dimension, PortalRay.eye(player), 8)) {
            var portal = face.portal();
            if (!message.face()
                .equals(portal.id())) continue;
            if (!face.group()
                .twoWay() && face.group()
                    .visibleTo(player.getUniqueID())
                && portal.hasFlag(PortalFlags.VISIBLE | PortalFlags.TELEPORTABLE)
                && !portal.hasFlag(PortalFlags.MIRROR)
                && !portal.hasFlag(PortalFlags.CLOSING)
                && Integer.parseInt(portal.targetDimension()) == message.destination())
                current = new PortalCameraExit(
                    face,
                    player.getUniqueID(),
                    view,
                    message.destination(),
                    Atmosphere.of(client.theWorld));
            return;
        }
    }

    private static boolean enabled(Minecraft client) {
        return PortalConfig.renderPortals && PortalConfig.seamlessTravel
            && PortalConfig.prepareDimensions
            && PortalConfig.maxDepth > 0
            && !client.gameSettings.debugCamEnable;
    }

    protected static void reset() {
        var state = current;
        if (state == null) return;
        current = null;
        ClientPortals.terrain()
            .distant()
            .revoke(
                state.exit.portal()
                    .id());
        if (!state.observing) return;
        var handler = Minecraft.getMinecraft()
            .getNetHandler();
        if (handler != null && handler.getNetworkManager()
            .isChannelOpen()) state.observe(false);
    }

    public static void revoke(UUID face) {
        if (current != null && current.entrance.portal()
            .id()
            .equals(face)) reset();
    }

    protected static boolean holds(PortalFace face) {
        return current != null && current.entrance == face;
    }

    protected static boolean matches(PortalFace entrance, PortalSnapshot portal) {
        return holds(entrance) && current.exit.portal() == portal;
    }

    protected static boolean temporary(PortalFace face) {
        return current != null && current.exit == face;
    }

    protected static Atmosphere sky(PortalSnapshot portal) {
        return current != null && current.exit.portal() == portal ? current.sky : null;
    }

    protected static PortalFace face(Minecraft client) {
        var state = current;
        if (state == null) return null;
        var player = client.thePlayer;
        if (player == null || player.dimension != state.destination || player.worldObj != client.theWorld) {
            if (!PortalHandoff.awaitingPosition(state.destination)) reset();
            return null;
        }
        var original = state.entrance;
        if (!enabled(client) || player != client.renderViewEntity
            || player.isDead
            || player.isPlayerSleeping()
            || client.gameSettings.thirdPersonView != state.perspective
            || !state.viewer.equals(player.getUniqueID())
            || ClientPortals.face(
                original.group()
                    .id(),
                original.role()) != original) {
            reset();
            return null;
        }
        if (original.group()
            .dimension() == state.destination && PortalHandoff.awaitingPosition(state.destination)) return null;
        return state.exit;
    }

    protected static List<PortalFace> probes(Minecraft client, List<PortalFace> faces) {
        var back = face(client);
        if (back == null) return faces;
        current.requestedEye = null;
        if (faces.isEmpty()) return List.of(back);
        var result = new ArrayList<PortalFace>(faces.size() + 1);
        result.addAll(faces);
        result.add(back);
        return result;
    }

    protected static void waiting(PortalFace face, Vec3D eye) {
        if (temporary(face)) current.requestedEye = eye;
    }

    /*
     * Only the camera arm can cross this temporary face. It is never registered in the world or targeting index.
     */
    protected static PortalSnapshot select(Minecraft client, Vec3D head, Vec3D eye, PortalSnapshot crossing) {
        var state = current;
        if (state == null) return crossing;
        var portal = state.exit.portal();
        var distance = portal.signedDistance(head);
        if (Math.abs(distance) < PortalViewTransition.PLANE_MARGIN)
            head = head.addScaled(portal.normalAt(head), PortalViewTransition.PLANE_MARGIN - distance);
        var requested = state.requestedEye;
        state.requestedEye = null;
        double fraction = portal.crossingFraction(head, eye, 0);
        boolean across = Double.isFinite(fraction);
        /*
         * Missing sections can shorten the native boom. Only the actual eye controls the composite.
         */
        if (!across && requested != null && crossing == null) fraction = portal.crossingFraction(head, requested, 0);
        boolean first = crossing == null || fraction < crossing.crossingFraction(head, eye, 0);
        if (!Double.isFinite(fraction) || !first) {
            reset();
            return crossing;
        }
        int now = client.thePlayer.ticksExisted;
        if (now - state.refresh >= 0 || !state.observing && requested != null) {
            boolean remote = requested != null || state.needsStream(client, eye);
            if (remote || state.observing) state.observe(remote);
            state.refresh = now + (remote ? 60 : 1);
        }
        return across ? portal : crossing;
    }

    private boolean needsStream(Minecraft client, Vec3D eye) {
        if (entrance.group()
            .dimension() != destination) return true;
        var source = exit.portal()
            .warp()
            .applyPoint(eye);
        return !LoadedRay.present(
            client.theWorld,
            MathHelper.floor_double(source.x()),
            MathHelper.floor_double(source.y()),
            MathHelper.floor_double(source.z()));
    }

    private void observe(boolean active) {
        observing = active;
        RemoteCalls.callServer(
            PortalStreaming.CAMERA,
            entrance.portal()
                .id(),
            active);
    }
}
