package dev.immersiveportals.classic.client;

import java.util.Random;
import java.util.concurrent.ThreadLocalRandom;

import net.minecraft.client.Minecraft;

import dev.immersiveportals.classic.config.PortalConfig;
import dev.immersiveportals.classic.core.geom.AnnulusShape;
import dev.immersiveportals.classic.core.geom.CylinderShape;
import dev.immersiveportals.classic.core.math.Vec3D;
import dev.immersiveportals.classic.core.portal.PortalFlags;
import dev.immersiveportals.classic.core.portal.PortalSnapshot;

public class PortalParticles {

    private PortalParticles() {}

    private static Vec3D sample(PortalSnapshot portal, Random random) {
        var shape = portal.shape();
        var bounds = shape.bounds();
        if (shape instanceof AnnulusShape ring) {
            double angle = random.nextDouble() * 2 * Math.PI;
            double inset = Math.min(0.25 * (1 - ring.innerRatio()), 0.04 / Math.min(bounds.width(), bounds.height()));
            double radius = random.nextBoolean() ? 1 - inset : ring.innerRatio() + inset;
            return portal.surfacePoint(
                bounds.centerU() + 0.5 * bounds.width() * radius * Math.cos(angle),
                bounds.centerV() + 0.5 * bounds.height() * radius * Math.sin(angle));
        }
        double u = bounds.minU() + random.nextDouble() * bounds.width();
        double v = bounds.minV() + random.nextDouble() * bounds.height();
        // A closed cylinder has two circular rims and no vertical seam.
        if (random.nextBoolean() && !(shape instanceof CylinderShape cylinder && cylinder.closed())) {
            double inset = Math.min(0.02, 0.25 * bounds.width());
            u = random.nextBoolean() ? bounds.minU() + inset : bounds.maxU() - inset;
        } else {
            double inset = Math.min(0.02, 0.25 * bounds.height());
            v = random.nextBoolean() ? bounds.minV() + inset : bounds.maxV() - inset;
        }
        return shape.contains(u, v) ? portal.surfacePoint(u, v) : null;
    }

    public static void tick(Minecraft client) {
        var world = client.theWorld;
        var player = client.thePlayer;
        if (!PortalConfig.portalParticles || world == null
            || player == null
            || client.gameSettings.particleSetting == 2) return;
        var random = ThreadLocalRandom.current();
        if (random.nextInt(client.gameSettings.particleSetting == 0 ? 4 : 8) != 0) return;
        var eye = new Vec3D(player.posX, player.posY, player.posZ);
        int budget = 8;
        for (var face : ClientPortals.nearby(player.dimension, eye, 24)) {
            var portal = face.portal();
            if (!portal.hasFlag(PortalFlags.VISIBLE) || !face.group()
                .visibleTo(player.getUniqueID()) || portal.distanceTo(eye) < 1.5) continue;
            var surface = sample(portal, random);
            if (surface == null) continue;
            var normal = portal.normalAt(surface);
            if (normal.dot(eye.sub(surface)) <= 0) continue;
            var point = surface.addScaled(normal, 0.012);
            var drift = normal.mul(0.06);
            world.spawnParticle("fireworksSpark", point.x(), point.y(), point.z(), drift.x(), drift.y(), drift.z());
            if (--budget == 0) return;
        }
    }
}
