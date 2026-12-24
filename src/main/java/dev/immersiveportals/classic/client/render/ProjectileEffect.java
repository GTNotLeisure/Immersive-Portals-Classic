package dev.immersiveportals.classic.client.render;

import org.lwjgl.opengl.GL11;

import dev.immersiveportals.classic.core.math.Frame3D;
import dev.immersiveportals.classic.core.math.Vec3D;
import dev.immersiveportals.classic.frameless.DoorEffect.Event;
import dev.immersiveportals.classic.frameless.DoorEffect.Phase;

public class ProjectileEffect {

    private static final double STEP = 3.0 / 32;

    private ProjectileEffect() {}

    public static void trail(WorldGuide guide, Vec3D eye, Event event, Vec3D from, double elapsed) {
        var flight = event.flight();
        double duration = flight.duration() / 20.0;
        if (elapsed > duration + .43) return;
        Vec3D delta = flight.impact()
            .sub(from);
        double length = delta.length();
        if (length < 1e-6) return;
        var aim = delta.div(length);
        var right = aim.anyPerpendicular();
        var axis = new Frame3D(from, right, aim.cross(right));
        double t = Math.min(1, elapsed / duration);
        boolean segmented = flight.delay() != 0 || !flight.terminal();
        double current = length * t * (segmented ? 1 : 1.44 - .44 * t);
        double earliest = Math.max(0, Math.min(1, (elapsed - .43) / duration));
        double visibleStart = length * earliest * (segmented ? 1 : 1.44 - .44 * earliest);
        double muzzle = flight.delay() == 0 ? 1 : 0;
        int first = Math.max((int) Math.ceil(muzzle / STEP), (int) (visibleStart / STEP));
        boolean second = event.phase() == Phase.SECOND;
        int seed = event.id()
            .hashCode();
        GL11.glBlendFunc(GL11.GL_ONE, GL11.GL_ONE_MINUS_SRC_ALPHA);
        GL11.glBegin(GL11.GL_QUADS);
        for (int pass = 0; pass <= 1; pass++) {
            for (int i = first; i * STEP < current; i++) {
                double offset = i * STEP;
                if (PortalNoise.cell(seed, i, 0) < .25) continue;
                double born = segmented ? offset / length
                    : (1.44 - Math.sqrt(1.44 * 1.44 - 1.76 * offset / length)) / .88;
                double life = (elapsed - duration * born) / (.25 + .17 * PortalNoise.cell(i, seed, 7));
                if (life < 0 || life > 1) continue;
                double amount = (1 - life) * PortalNoise.smooth((offset - muzzle) / 1.5);
                double jitter = .055 + .08 * life;
                var point = axis.toWorld(
                    (PortalNoise.cell(i, seed, 1) - .5) * jitter,
                    (PortalNoise.cell(i, seed, 2) - .5) * jitter,
                    offset);
                int bright = second ? 0xffecff : 0xf6ecff, mid = second ? 0xd678fa : 0xaa78ff;
                int dark = second ? 0x6e1ea0 : 0x461eaa;
                int tint = life < .5 ? Vortex.mix(bright, mid, 2 * life) : Vortex.mix(mid, dark, 2 * life - 1);
                double half = (3 - 2 * life) / 32;
                cube(guide, point, half * (pass == 0 ? 1 : 1.28), tint, amount * (pass == 0 ? .8 : .13), pass != 0);
            }
            if (pass == 0) {
                GL11.glEnd();
                GL11.glBlendFunc(GL11.GL_ONE, GL11.GL_ONE);
                GL11.glBegin(GL11.GL_QUADS);
            }
        }
        for (int i = 0; i < 36 && t < 1; i++) {
            double lag = i * 2.5 / 36, offset = current - lag;
            if (offset <= muzzle) break;
            double phase = elapsed * 16 - lag * 6;
            for (int direction = -1; direction <= 1; direction += 2) {
                var point = axis.toWorld(direction * .09 * Math.cos(phase), direction * .09 * Math.sin(phase), offset);
                cube(guide, point, .023, second ? 0xffbcff : 0xdfd7ff, .41 * (1 - lag / 2.5), true);
            }
        }
        GL11.glEnd();
        if (elapsed <= duration) sphere(guide, eye, from.addScaled(aim, current), elapsed, second);
        GL11.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA);
    }

    private static void cube(WorldGuide guide, Vec3D center, double half, int rgb, double alpha, boolean additive) {
        Vortex.color(rgb, alpha, additive ? 0 : alpha);
        for (int axis = 0; axis < 3; axis++) {
            var n = Vec3D.unit(axis);
            ObstructionGuide.quad(guide, center.addScaled(n, half), axis, half);
            ObstructionGuide.quad(guide, center.addScaled(n, -half), axis, half);
        }
    }

    private static void sphere(WorldGuide guide, Vec3D eye, Vec3D center, double elapsed, boolean second) {
        var normal = eye.sub(center)
            .normalized();
        if (normal == Vec3D.ZERO) return;
        var horizontal = Vec3D.UNIT_Y.cross(normal)
            .normalized();
        if (horizontal == Vec3D.ZERO) horizontal = normal.anyPerpendicular();
        landing(
            guide,
            new Frame3D(center, horizontal, normal.cross(horizontal)),
            second,
            elapsed,
            .35 + .65 * PortalNoise.smooth(elapsed / .12),
            1,
            1);
    }

    public static void landing(WorldGuide guide, Frame3D pose, boolean second, double elapsed, double size,
        double depth, double alpha) {
        var basis = guide.relative(pose);
        double radius = .22 * size;
        GL11.glBlendFunc(GL11.GL_ONE, GL11.GL_ONE_MINUS_SRC_ALPHA);
        GL11.glBegin(GL11.GL_QUADS);
        double step = radius / 7;
        for (int j = -7; j <= 7; j++) {
            for (int i = -7; i <= 7; i++) {
                double r = Math.hypot(i, j) / 7.5;
                if (r >= 1) continue;
                int color = Vortex.tint(r, Math.atan2(j, i), elapsed * 4.84, elapsed, 12);
                if (second) color = Vortex.mix(color, 0xf452d5, r * .34);
                Vortex.color(color, .94 * alpha, .94 * alpha);
                var p = basis.toWorld(i * step, j * step, radius * depth * Math.sqrt(1 - r * r));
                billboard(basis, p, .51 * step);
            }
        }
        GL11.glEnd();
        GL11.glBlendFunc(GL11.GL_ONE, GL11.GL_ONE);
        GL11.glBegin(GL11.GL_TRIANGLE_FAN);
        Vortex.color(second ? 0xff99db : 0xcf9dff, .63 * alpha, 0);
        vertex(basis.origin());
        Vortex.color(0, 0, 0);
        for (int i = 0; i <= 32; i++) {
            double theta = Math.PI * i / 16;
            vertex(basis.toWorld(radius * 2.2 * Math.cos(theta), radius * 2.2 * Math.sin(theta), 0));
        }
        GL11.glEnd();
    }

    public static void contact(WorldGuide guide, Frame3D pose, int seed, double age, boolean second, boolean failure) {
        if (age < 0 || age > (failure ? .75 : 1.6)) return;
        var basis = guide.relative(pose);
        int color = failure ? 0xff5863 : second ? 0xfb91f7 : 0xcaa7ff;
        double life = Math.min(1, age / .75);
        GL11.glBlendFunc(GL11.GL_ONE, GL11.GL_ONE);
        GL11.glBegin(GL11.GL_QUADS);
        if (failure && age < .14) {
            Vortex.color(0xffc7ba, .63 * (1 - age / .14), 0);
            billboard(basis, basis.toWorld(0, 0, .012), .20 + age * 1.4);
        }
        for (int i = 0; i < (failure ? 18 : 8) && life < 1; i++) {
            double angle = PortalNoise.cell(i, seed, 3) * Math.PI * 2;
            double offset = (.13 + .73 * life) * (.55 + PortalNoise.cell(seed, i, 4)) * (failure ? 1 : .45);
            var position = pose.toWorld(
                Math.cos(angle) * offset,
                Math.sin(angle) * offset,
                (.08 + .75 * life) * PortalNoise.cell(seed, i, 5));
            cube(
                guide,
                position.add(0, -.54 * life * life, 0),
                .024 * (1 - life) + .008,
                color,
                .86 * (1 - life),
                true);
        }
        GL11.glEnd();
        if (failure) {
            double ease = 1 - (1 - life) * (1 - life);
            ring(basis, color, .95 * ease, .054 * (1 - life), .81 * (1 - life));
            ring(basis, 0xffd0c0, .55 * ease, .029 * (1 - life), .62 * (1 - life));
        } else {
            ring(basis, color, .13 + .26 * PortalNoise.smooth(age / .35), .021, .44 * (1 - age / 1.6));
        }
        GL11.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA);
    }

    private static void ring(Frame3D basis, int rgb, double radius, double width, double alpha) {
        Vortex.color(rgb, alpha, 0);
        GL11.glBegin(GL11.GL_QUAD_STRIP);
        for (int i = 0; i <= 40; i++) {
            double theta = Math.PI * i / 20;
            double x = Math.cos(theta), y = Math.sin(theta);
            vertex(basis.toWorld(radius * x, radius * y, .012));
            vertex(basis.toWorld((radius + width) * x, (radius + width) * y, .012));
        }
        GL11.glEnd();
    }

    private static void billboard(Frame3D basis, Vec3D c, double half) {
        var u = basis.axisU()
            .mul(half);
        var v = basis.axisV()
            .mul(half);
        vertex(
            c.sub(u)
                .sub(v));
        vertex(
            c.add(u)
                .sub(v));
        vertex(
            c.add(u)
                .add(v));
        vertex(
            c.sub(u)
                .add(v));
    }

    private static void vertex(Vec3D p) {
        GL11.glVertex3d(p.x(), p.y(), p.z());
    }
}
