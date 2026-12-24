package dev.immersiveportals.classic.client.render;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import net.minecraft.client.Minecraft;
import net.minecraft.client.particle.EntityFX;
import net.minecraft.util.MathHelper;
import net.minecraft.world.World;

import dev.immersiveportals.classic.ImmersivePortals;
import dev.immersiveportals.classic.client.ClientPortals;
import dev.immersiveportals.classic.compat.SectionIds;
import dev.immersiveportals.classic.config.PortalConfig;
import dev.immersiveportals.classic.core.math.Vec3D;
import dev.immersiveportals.classic.core.plan.ViewPlanner;
import dev.immersiveportals.classic.core.portal.PortalFlags;
import dev.immersiveportals.classic.core.portal.PortalSnapshot;
import dev.immersiveportals.classic.net.BlockEffectMessage.Effect;
import dev.immersiveportals.classic.net.BlockEffectMessage.Kind;
import dev.immersiveportals.classic.net.SceneEffectMessage.Emission;
import dev.immersiveportals.classic.net.SceneSoundMessage.Sound;
import dev.immersiveportals.classic.portal.BlockBounds;

public class SceneEffects {

    private static ViewPlanner.Plan views = ViewPlanner.Plan.EMPTY;
    private static String localDimension;
    private static World target;
    private static int remaining = 2048;
    private static final Set<Class<?>> WARNED = new HashSet<>();

    private SceneEffects() {}

    public static void observe(ViewPlanner.Plan plan) {
        views = plan;
        localDimension = plan.roots()
            .isEmpty() ? null
                : plan.roots()
                    .get(0)
                    .portal()
                    .dimension();
    }

    public static void tick() {
        remaining = 2048;
    }

    public static World target() {
        return target != null && Minecraft.getMinecraft()
            .func_152345_ab() ? target : null;
    }

    public static void attach(EntityFX particle) {
        var scene = target();
        if (scene == null || particle == null) return;
        if (particle.worldObj != scene) particle.worldObj = scene;
        particle.dimension = scene.provider.dimensionId;
    }

    public static void nativeEffect(World world, Runnable action) {
        if (!Minecraft.getMinecraft()
            .func_152345_ab()) return;
        var previous = target;
        target = world;
        try {
            action.run();
        } finally {
            target = previous;
        }
    }

    /** Vanilla can receive an auxiliary packet within 64 blocks but filter its particles at 16. */
    public static double radius(double vanilla, double x, double y, double z) {
        if (target() != null) return Double.POSITIVE_INFINITY;
        if (views.viewCount() == 0) return vanilla;
        var mc = Minecraft.getMinecraft();
        if (!mc.func_152345_ab() || mc.theWorld == null
            || mc.renderViewEntity == null
            || mc.renderViewEntity.getDistanceSq(x, y, z) <= vanilla * vanilla) return vanilla;
        return nearby(views.roots(), localDimension, x, y, z, vanilla * vanilla) ? Double.POSITIVE_INFINITY : vanilla;
    }

    private static boolean nearby(List<ViewPlanner.Node> nodes, String dimension, double x, double y, double z,
        double limitSquared) {
        for (ViewPlanner.Node node : nodes) {
            if (node.portal()
                .targetDimension()
                .equals(dimension)) {
                var eye = node.eyeInTarget();
                double dx = eye.x() - x, dy = eye.y() - y, dz = eye.z() - z;
                if (dx * dx + dy * dy + dz * dz <= limitSquared) return true;
            }
            if (!node.children()
                .isEmpty() && nearby(node.children(), dimension, x, y, z, limitSquared)) return true;
        }
        return false;
    }

    private static class Listener {

        private final Vec3D eye;
        private final Vec3D center;
        private final String dimension;
        private double range;
        private Vec3D sound;

        private Listener(Vec3D eye, Vec3D center, int dimension, double range) {
            this.eye = eye;
            this.center = center;
            this.dimension = Integer.toString(dimension);
            this.range = range;
        }

        private void inspect(List<ViewPlanner.Node> nodes) {
            for (var node : nodes) {
                if (node.parent() != null && node.portal()
                    .targetDimension()
                    .equals(dimension)) trace(node.portal(), node.parent());
                if (!node.children()
                    .isEmpty()) inspect(node.children());
            }
        }

        private void trace(PortalSnapshot portal, ViewPlanner.Node parent) {
            double length = 0;
            var end = center;
            while (true) {
                if (!portal.hasFlag(PortalFlags.VISIBLE) || portal.hasFlag(PortalFlags.MIRROR)
                    || portal.hasFlag(PortalFlags.CLOSING)) return;
                var from = parent == null ? eye : parent.eyeInTarget();
                var point = portal.warp()
                    .inverse()
                    .applyPoint(end);
                double t = portal.crossingFraction(from, point, 0);
                if (!Double.isFinite(t)) return;
                var hit = from.lerp(point, t);
                length += portal.warp()
                    .applyPoint(hit)
                    .distanceTo(end);
                if (length >= range) return;
                if (parent == null) {
                    length += from.distanceTo(hit);
                    if (length < range) {
                        sound = eye.addScaled(
                            point.sub(eye)
                                .normalized(),
                            length);
                        range = length;
                    }
                    return;
                }
                end = hit;
                portal = parent.portal();
                parent = parent.parent();
            }
        }
    }

    public static Vec3D sound(Minecraft client, int dimension, Vec3D center, double range) {
        if (client.thePlayer == null || client.theWorld == null) return null;
        var view = client.thePlayer.getPosition(1);
        var eye = new Vec3D(view.xCoord, view.yCoord, view.zCoord);
        var listener = new Listener(eye, center, dimension, range);
        // Keep nearby off-screen openings audible, even when the player is facing away from them.
        for (var face : ClientPortals.nearby(client.thePlayer.dimension, eye, range)) {
            if (face.portal()
                .targetDimension()
                .equals(listener.dimension)) listener.trace(face.portal(), null);
        }
        listener.inspect(views.roots());
        return listener.sound;
    }

    public static void receive(int viewer, Sound sound) {
        var mc = Minecraft.getMinecraft();
        if (!PortalConfig.sceneSounds || mc.thePlayer == null
            || mc.theWorld == null
            || mc.thePlayer.dimension != viewer) return;
        var p = sound.center();
        if (ClientPortals.terrain()
            .loadedWorld(
                mc,
                sound.dimension(),
                MathHelper.floor_double(p.x()),
                MathHelper.floor_double(p.y()),
                MathHelper.floor_double(p.z()))
            == null) return;
        var projected = sound(mc, sound.dimension(), p, sound.radius());
        if (projected != null) mc.theWorld.playSound(
            projected.x(),
            projected.y(),
            projected.z(),
            sound.name(),
            Math.min(8, sound.volume()),
            sound.pitch(),
            false);
    }

    public static boolean visible(int dimension, Vec3D point, double range) {
        return nearby(views.roots(), Integer.toString(dimension), point.x(), point.y(), point.z(), range * range);
    }

    /** S28 travels farther than a client chunk watch. Use the same scene as the portal mesh in that gap. */
    public static boolean routeAuxiliary(int event, int x, int y, int z, int data) {
        if (event < 2000 || event > 2006 || target != null || remaining <= 0 || views.viewCount() == 0) return false;
        var mc = Minecraft.getMinecraft();
        if (!mc.func_152345_ab() || mc.thePlayer == null
            || mc.theWorld == null
            || mc.thePlayer.getDistanceSq(x + .5, y + .5, z + .5) <= 256) return false;
        int dimension = mc.thePlayer.dimension;
        var point = new Vec3D(x, y, z);
        if (!visible(dimension, point, event == 2001 ? 64 : 16)) return false;
        var world = ClientPortals.terrain()
            .loadedWorld(mc, dimension, x, y, z);
        if (world == null || world == mc.theWorld && event != 2001) return false;
        var emission = new Emission(dimension, point, event, data, null, 0, Vec3D.ZERO, 0);
        if (!emission.valid()) return false;
        emit(mc, world, dimension, emission, x, y, z);
        return true;
    }

    public static void receive(int viewer, Emission emission) {
        var mc = Minecraft.getMinecraft();
        if (mc.thePlayer == null || mc.theWorld == null
            || mc.thePlayer.dimension != viewer
            || mc.renderGlobal == null
            || remaining <= 0) return;
        var point = emission.point();
        int dim = emission.dimension(), event = emission.event();
        if (!visible(dim, point, event == 2001 ? 64 : 16)) return;
        int x = MathHelper.floor_double(point.x()), y = MathHelper.floor_double(point.y());
        int z = MathHelper.floor_double(point.z());
        var world = ClientPortals.terrain()
            .loadedWorld(mc, dim, x, y, z);
        if (world != null) emit(mc, world, viewer, emission, x, y, z);
    }

    private static void emit(Minecraft mc, World world, int viewer, Emission emission, int x, int y, int z) {
        int dim = emission.dimension(), event = emission.event();
        if (event == 2001) {
            int bits = SectionIds.effectBits();
            int id = emission.data() & ((1 << bits) - 1);
            int metadata = (emission.data() >>> bits) & 255;
            var center = new Vec3D(x + .5, y + .5, z + .5);
            remaining -= 64;
            PortalBlockEffects.receive(
                new Effect(Kind.BREAK, viewer, dim, x, y, z, id, metadata, 1, center, sound(mc, dim, center, 16)));
            return;
        }
        var previous = target;
        target = world;
        try {
            if (event == 0) {
                particles(mc, world, emission);
            } else {
                remaining -= switch (event) {
                    case 2002, 2003 -> 108;
                    case 2004 -> 40;
                    case 2005 -> emission.data() == 0 ? 15 : emission.data();
                    case 2006 -> 375;
                    default -> 10;
                };
                try (var bounds = event == 2005 ? new BlockBounds(world.getBlock(x, y, z)) : null) {
                    mc.renderGlobal.playAuxSFX(null, event, x, y, z, emission.data());
                }
            }
        } catch (RuntimeException | LinkageError failure) {
            warn(failure);
        } finally {
            target = previous;
        }
    }

    private static void particles(Minecraft mc, World world, Emission emission) {
        var p = emission.point();
        var v = emission.spread();
        double speed = emission.speed();
        if (emission.count() == 0) {
            remaining--;
            mc.renderGlobal
                .doSpawnParticle(emission.name(), p.x(), p.y(), p.z(), speed * v.x(), speed * v.y(), speed * v.z());
            return;
        }
        int count = Math.min(remaining, emission.count());
        remaining -= count;
        var random = world.rand;
        for (int i = 0; i < count; i++) {
            mc.renderGlobal.doSpawnParticle(
                emission.name(),
                p.x() + random.nextGaussian() * v.x(),
                p.y() + random.nextGaussian() * v.y(),
                p.z() + random.nextGaussian() * v.z(),
                random.nextGaussian() * speed,
                random.nextGaussian() * speed,
                random.nextGaussian() * speed);
        }
    }

    public static void spawn(World world, String name, double x, double y, double z, double vx, double vy, double vz) {
        var mc = Minecraft.getMinecraft();
        if (!mc.func_152345_ab() || mc.renderGlobal == null || mc.theWorld == null) return;
        var previous = target;
        if (previous == null) {
            if (remaining <= 0) return;
            remaining--;
        }
        target = world;
        try {
            mc.renderGlobal.doSpawnParticle(name, x, y, z, vx, vy, vz);
        } catch (RuntimeException | LinkageError failure) {
            warn(failure);
        } finally {
            target = previous;
        }
    }

    private static void warn(Throwable failure) {
        if (WARNED.add(failure.getClass())) ImmersivePortals.LOG.warn("Unable to create scene effect", failure);
    }
}
