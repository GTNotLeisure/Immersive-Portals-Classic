package dev.immersiveportals.classic.compat;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import net.minecraft.block.Block;
import net.minecraft.client.renderer.entity.RenderManager;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.world.WorldServer;

import org.joml.Vector3d;

import cpw.mods.fml.common.Optional;
import cpw.mods.fml.relauncher.Side;
import cpw.mods.fml.relauncher.SideOnly;
import dev.immersiveportals.classic.api.PortalAttachment;
import dev.immersiveportals.classic.api.PortalGroup;
import dev.immersiveportals.classic.client.ClientPortals;
import dev.immersiveportals.classic.compat.LivePortalLinks.State;
import dev.immersiveportals.classic.config.PortalConfig;
import dev.immersiveportals.classic.core.geom.PolygonShape;
import dev.immersiveportals.classic.core.math.Frame3D;
import dev.immersiveportals.classic.core.math.Vec3D;
import dev.immersiveportals.classic.core.portal.PortalFlags;
import dev.immersiveportals.classic.core.portal.PortalSnapshot;
import gcewing.sg.SGState;
import gcewing.sg.blocks.SGBaseBlock;
import gcewing.sg.blocks.SGRingBlock;
import gcewing.sg.tileentities.SGBaseTE;
import gcewing.sg.utils.Trans3;

public class SGCraftPortals {

    private static final PolygonShape RING = PolygonShape.ellipse(4.04, 4.04, 64);
    private static final PortalAttachment SOURCE = new PortalAttachment(Mods.Id.SGCRAFT, 0, 0);
    private static final double OPEN_FADE_SECONDS = 0.55;
    private static final double CLOSE_FADE_SECONDS = 0.45;
    private static final Map<UUID, Transition> TRANSITIONS = new HashMap<>();

    public interface Endpoint {

        TileEntity ipclassic$connectedGate();

        boolean ipclassic$initiator();
    }

    private record Transition(State state, long sinceNanos, double start) {

        private double reveal(long now) {
            double elapsed = Math.max(0, now - sinceNanos) * 1e-9;
            return switch (state) {
                case WARMING -> 0;
                case ACTIVE -> 1 - (1 - start) * Math.pow(Math.max(0, 1 - elapsed / OPEN_FADE_SECONDS), 3);
                case CLOSING -> start * Math.pow(Math.max(0, 1 - elapsed / CLOSE_FADE_SECONDS), 2);
            };
        }
    }

    private SGCraftPortals() {}

    @Optional.Method(modid = Mods.Id.SGCRAFT)
    public static boolean isStargateBlock(Block block) {
        return block instanceof SGBaseBlock || block instanceof SGRingBlock;
    }

    /** Called before the native entity scan. Only a reciprocal link can take over that scan. */
    @Optional.Method(modid = Mods.Id.SGCRAFT)
    public static boolean sync(SGBaseTE gate, boolean isInitiator, boolean twoWay) {
        if (gate == null || !(gate.getWorldObj() instanceof WorldServer world)) return false;
        var link = LivePortalLinks.find(gate);
        if (!PortalConfig.sgcraftPortals || gate.isInvalid()
            || !gate.isMerged
            || !gate.isConnected()
            || gate.irisIsClosed()) {
            if (link != null) LivePortalLinks.remove(gate);
            return false;
        }
        // SGCraft clears the remote address and initiator bit before entering its disconnect animation.
        if (gate.state == SGState.Disconnecting) {
            if (link != null) link.state(
                State.CLOSING,
                link.binding()
                    .group()
                    .twoWay());
            return false;
        }
        if (!(gate instanceof Endpoint endpoint) || !(endpoint.ipclassic$connectedGate() instanceof SGBaseTE peer)
            || peer == gate
            || peer.isInvalid()
            || !peer.isMerged
            || peer.irisIsClosed()
            || !peer.isConnected()
            || !(peer.getWorldObj() instanceof WorldServer target)
            || !(peer instanceof Endpoint other)) {
            if (link != null) LivePortalLinks.remove(gate);
            return false;
        }
        if (peer.state == SGState.Disconnecting) {
            if (link != null) link.state(
                State.CLOSING,
                link.binding()
                    .group()
                    .twoWay());
            return false;
        }
        if (other.ipclassic$connectedGate() != gate || other.ipclassic$initiator() == isInitiator) {
            LivePortalLinks.remove(gate);
            return false;
        }
        var state = gate.state == SGState.Connected && peer.state == SGState.Connected ? State.ACTIVE : State.WARMING;
        if (link != null && (link.other(gate) != peer || (link.first() == gate) != isInitiator
            || !link.binding()
                .active())) {
            LivePortalLinks.remove(gate);
            link = null;
        }
        if (link == null) {
            link = isInitiator
                ? LivePortalLinks.connect(
                    world,
                    gate,
                    gateFrame(gate),
                    target,
                    peer,
                    gateFrame(peer),
                    RING,
                    SOURCE,
                    state,
                    twoWay,
                    false)
                : LivePortalLinks.connect(
                    target,
                    peer,
                    gateFrame(peer),
                    world,
                    gate,
                    gateFrame(gate),
                    RING,
                    SOURCE,
                    state,
                    twoWay,
                    false);
        } else {
            link.state(state, twoWay);
        }
        return link != null && link.active();
    }

    @SideOnly(Side.CLIENT)
    public static void transition(UUID id, PortalGroup group) {
        if (group == null || !SOURCE.equals(group.attachment())) {
            TRANSITIONS.remove(id);
            return;
        }
        var state = group.primary()
            .hasFlag(PortalFlags.CLOSING) ? State.CLOSING
                : group.primary()
                    .hasFlag(PortalFlags.TELEPORTABLE) ? State.ACTIVE : State.WARMING;
        var old = TRANSITIONS.get(id);
        if (old != null && old.state() == state) return;
        long now = System.nanoTime();
        TRANSITIONS.put(id, new Transition(state, now, old == null ? 0 : old.reveal(now)));
    }

    @SideOnly(Side.CLIENT)
    public static void clearTransitions() {
        TRANSITIONS.clear();
    }

    @SideOnly(Side.CLIENT)
    public static double portalReveal(PortalSnapshot portal) {
        if (TRANSITIONS.isEmpty()) return 1;
        var face = ClientPortals.attached(portal.id());
        if (face == null) return 1;
        var transition = TRANSITIONS.get(
            face.group()
                .id());
        return transition == null ? 1 : transition.reveal(System.nanoTime());
    }

    @SideOnly(Side.CLIENT)
    @Optional.Method(modid = Mods.Id.SGCRAFT)
    public static boolean hideEventHorizon(SGBaseTE gate) {
        if (!PortalConfig.sgcraftPortals || !PortalConfig.renderPortals
            || gate == null
            || gate.getWorldObj() == null
            || gate.state != SGState.Connected
            || gate.irisIsClosed()) return false;
        var center = gateFrame(gate).origin();
        for (var face : ClientPortals.nearby(gate.getWorldObj().provider.dimensionId, center, 0.01)) {
            if (!SOURCE.equals(
                face.group()
                    .attachment())
                || !face.portal()
                    .frame()
                    .origin()
                    .approxEquals(center, .01))
                continue;
            var eye = new Vec3D(RenderManager.renderPosX, RenderManager.renderPosY, RenderManager.renderPosZ);
            if (face.portal()
                .faces(eye, 0) && portalReveal(face.portal()) >= 1) return true;
        }
        return false;
    }

    @Optional.Method(modid = Mods.Id.SGCRAFT)
    private static Frame3D gateFrame(SGBaseTE gate) {
        Trans3 t = gate.localToGlobalTransformation();
        Vector3d origin = t.p(new Vector3d(0, 2.0, 0));
        Vector3d u = t.v(new Vector3d(1, 0, 0));
        Vector3d v = t.v(new Vector3d(0, 1, 0));
        return new Frame3D(
            new Vec3D(origin.x, origin.y, origin.z),
            new Vec3D(u.x, u.y, u.z).normalized(),
            new Vec3D(v.x, v.y, v.z).normalized());
    }
}
