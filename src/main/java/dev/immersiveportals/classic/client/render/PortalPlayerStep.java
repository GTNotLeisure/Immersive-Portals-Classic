package dev.immersiveportals.classic.client.render;

import java.lang.ref.WeakReference;

import net.minecraft.client.Minecraft;
import net.minecraft.client.entity.EntityClientPlayerMP;

import dev.immersiveportals.classic.client.ClientPortals;
import dev.immersiveportals.classic.client.PortalHandoff;
import dev.immersiveportals.classic.core.math.Vec3D;
import dev.immersiveportals.classic.travel.PortalContact;
import dev.immersiveportals.classic.travel.TravelMessage;

public class PortalPlayerStep implements AutoCloseable {

    private static WeakReference<EntityClientPlayerMP> viewer = new WeakReference<>(null);
    private static int drawnTick;
    private static double shownX, shownY, shownZ;
    private static PortalPlayerStep landing;
    private final Vec3D origin;
    private final Vec3D advance;
    private final int tick;
    private final int correction;
    private EntityClientPlayerMP drawing;
    private double prevX, prevY, prevZ;
    private double lastX, lastY, lastZ;
    private double capeX, capeY, capeZ;

    private PortalPlayerStep(EntityClientPlayerMP player, Vec3D advance) {
        origin = new Vec3D(player.posX, player.posY, player.posZ);
        this.advance = advance;
        tick = player.ticksExisted;
        correction = PortalHandoff.correction();
    }

    /*
     * The server can confirm the start of a step the client has already shown through the entrance.
     */
    public static Vec3D capture(EntityClientPlayerMP player, TravelMessage message) {
        if (viewer.get() != player || player.ticksExisted != drawnTick || message.face() == null) return null;
        var start = new Vec3D(player.lastTickPosX, player.lastTickPosY, player.lastTickPosZ);
        var shown = new Vec3D(shownX, shownY, shownZ);
        if (start.approxEquals(shown, 1e-5)) return null;
        var target = message.position()
            .add(0, player.yOffset, 0);
        for (var face : ClientPortals.nearby(player.dimension, start, 6)) {
            var portal = face.portal();
            if (!message.face()
                .equals(portal.id())) continue;
            var warp = portal.warp();
            var normal = portal.frame()
                .normal();
            if (message.boundary() && PortalContact.horizontal(normal) && !portal.curved()) {
                var edge = start.add(0, (normal.y() > 0 ? 0 : player.height) - player.yOffset, 0);
                if (Math.abs(portal.signedDistance(edge)) <= 1e-5 && portal.projectsInside(edge))
                    return warp.applyVector(shown.sub(start));
            }
            if (!warp.applyPoint(start)
                .approxEquals(target, .001)) return null;
            return warp.applyPoint(shown)
                .sub(target);
        }
        return null;
    }

    public static void confirm(EntityClientPlayerMP player, Vec3D advance) {
        if (advance == null) {
            landing = null;
            return;
        }
        viewer = new WeakReference<>(player);
        landing = new PortalPlayerStep(player, advance);
        drawnTick = -1;
    }

    public static PortalPlayerStep frame(Minecraft client, float partial) {
        var player = client.thePlayer;
        if (player == null || player != client.renderViewEntity || client.gameSettings.debugCamEnable) {
            viewer.clear();
            landing = null;
            return null;
        }
        if (player != viewer.get()) {
            viewer = new WeakReference<>(player);
            landing = null;
        }
        var scope = landing == null ? null : landing.begin(player);
        drawnTick = player.ticksExisted;
        shownX = player.lastTickPosX + (player.posX - player.lastTickPosX) * partial;
        shownY = player.lastTickPosY + (player.posY - player.lastTickPosY) * partial;
        shownZ = player.lastTickPosZ + (player.posZ - player.lastTickPosZ) * partial;
        return scope;
    }

    /*
     * Follow only the first real destination sweep, including gravity and collision clipping.
     */
    private PortalPlayerStep begin(EntityClientPlayerMP player) {
        if (drawing != null) return null;
        if (player.ticksExisted - tick > 1 || PortalHandoff.correction() != correction
            || player.isRiding()
            || player.isPlayerSleeping()
            || !player.isEntityAlive()
            || player.lastTickPosX != origin.x()
            || player.lastTickPosY != origin.y()
            || player.lastTickPosZ != origin.z()) {
            landing = null;
            return null;
        }
        var motion = new Vec3D(player.posX, player.posY, player.posZ).sub(origin);
        double forward = advance.dot(motion);
        if (!(forward > 0) || forward * forward < .9 * advance.lengthSquared() * motion.lengthSquared()) return null;
        int axis = motion.dominantAxis();
        double fraction = Math.min(1, advance.get(axis) / motion.get(axis));
        if (!(fraction > 0)) return null;
        var from = origin.addScaled(motion, fraction);
        drawing = player;
        prevX = player.prevPosX;
        prevY = player.prevPosY;
        prevZ = player.prevPosZ;
        lastX = player.lastTickPosX;
        lastY = player.lastTickPosY;
        lastZ = player.lastTickPosZ;
        capeX = player.field_71091_bM;
        capeY = player.field_71096_bN;
        capeZ = player.field_71097_bO;
        player.field_71091_bM += from.x() - prevX;
        player.field_71096_bN += from.y() - prevY;
        player.field_71097_bO += from.z() - prevZ;
        player.lastTickPosX = player.prevPosX = from.x();
        player.lastTickPosY = player.prevPosY = from.y();
        player.lastTickPosZ = player.prevPosZ = from.z();
        return this;
    }

    @Override
    public void close() {
        drawing.prevPosX = prevX;
        drawing.prevPosY = prevY;
        drawing.prevPosZ = prevZ;
        drawing.lastTickPosX = lastX;
        drawing.lastTickPosY = lastY;
        drawing.lastTickPosZ = lastZ;
        drawing.field_71091_bM = capeX;
        drawing.field_71096_bN = capeY;
        drawing.field_71097_bO = capeZ;
        drawing = null;
    }
}
