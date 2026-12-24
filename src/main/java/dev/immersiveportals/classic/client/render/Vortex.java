package dev.immersiveportals.classic.client.render;

import org.lwjgl.opengl.GL11;

import dev.immersiveportals.classic.core.geom.FramelessShape;
import dev.immersiveportals.classic.core.math.Frame3D;
import dev.immersiveportals.classic.core.math.Vec3D;

public class Vortex {

    private static final int[] PALETTE = { 0x110326, 0x4d1cd1, 0xbd2edb, 0xe6bdff, 0xc76eff, 0xfff0ff };
    private static final double STEP = 1.0 / 16;

    private Vortex() {}

    public static int mix(int a, int b, double value) {
        double f = Math.max(0, Math.min(1, value));
        int r = (int) Math.round((a >> 16 & 255) * (1 - f) + (b >> 16 & 255) * f);
        int g = (int) Math.round((a >> 8 & 255) * (1 - f) + (b >> 8 & 255) * f);
        int blue = (int) Math.round((a & 255) * (1 - f) + (b & 255) * f);
        return (r << 16) | (g << 8) | blue;
    }

    private static double wave(double x) {
        return .5 + .5 * Math.cos(x);
    }

    public static int tint(double radius, double angle, double spin, double seconds, int steps) {
        double phase = angle - spin + 1.7 * radius;
        double main = wave(3 * phase + 1.9 * radius);
        double threads = wave(5 * phase - radius * 9 + spin * .52);
        double rings = wave(radius * 28 + seconds * 5);
        double intensity = .64 * main * main + .19 * threads * threads + .17 * rings;
        intensity = Math.rint(intensity * steps) / steps;
        int color = intensity < .38 ? mix(PALETTE[0], PALETTE[1], intensity / .38)
            : intensity < .77 ? mix(PALETTE[1], PALETTE[2], (intensity - .38) / .39)
                : mix(PALETTE[2], PALETTE[3], (intensity - .77) / .23);
        double core = 1 - PortalNoise.smooth(radius / (.20 + .035 * Math.sin(seconds * Math.PI * 2)));
        color = mix(color, PALETTE[5], core);
        if (radius > .86) color = mix(color, PALETTE[4], PortalNoise.smooth((radius - .86) / .14) * .78);
        if (radius > .955) color = mix(color, PALETTE[3], (radius - .955) / .045);
        return color;
    }

    public static double lensRadius(double angle, double spin) {
        return .92 + .06 * Math.sin(5 * angle - spin) + .03 * Math.cos(11 * angle + spin * 1.32);
    }

    public static void color(int rgb, double intensity, double alpha) {
        float gain = (float) (intensity / 255);
        GL11.glColor4f((rgb >> 16 & 255) * gain, (rgb >> 8 & 255) * gain, (rgb & 255) * gain, (float) alpha);
    }

    public record State(double size, double hole, double spin, double brightness, double red, double seconds) {}

    /**
     * Use per-cell colors at the rim and group equal interior spans into a single draw.
     */
    public static void opening(WorldGuide guide, Frame3D frame, FramelessShape door, Vec3D eye, State state) {
        if (state.size < .001 || state.hole >= 1) return;
        var basis = guide.relative(frame);
        double depth = Math.copySign(.019, frame.signedDistance(eye));
        if (VortexProgram.draw(frame, basis, door, depth, state)) return;
        double w = door.radiusU() * state.size, h = door.radiusV() * state.size;
        double bottom = Math.max(-h, door.bottom());
        int a = (int) Math.ceil(w / STEP), b = (int) Math.ceil(h / STEP);
        double phase = frame.origin()
            .dot(frame.axisV()) * 16;
        phase = (phase - Math.floor(phase)) * STEP;
        GL11.glBegin(GL11.GL_QUADS);
        for (int j = (int) Math.floor((bottom + phase) / STEP); j <= b; j++) {
            double v = (j + .5) * STEP - phase;
            if (v < bottom || v >= h) continue;
            int last = -1;
            double start = 0;
            for (int i = -a; i <= a; i++) {
                double u = (i + .5) * STEP;
                int rgb = i == a ? -1 : sample(frame, u, v, w, h, i, j, state);
                if (last == rgb) continue;
                if (last >= 0) {
                    color(last, state.brightness, .91);
                    double end = i * STEP, lo = Math.max(bottom, v - .5 * STEP), hi = v + .5 * STEP;
                    vertex(basis, start, lo, depth);
                    vertex(basis, end, lo, depth);
                    vertex(basis, end, hi, depth);
                    vertex(basis, start, hi, depth);
                }
                last = rgb;
                start = i * STEP;
            }
        }
        GL11.glEnd();
    }

    private static int sample(Frame3D frame, double u, double v, double w, double h, int i, int j, State state) {
        double x = u / w, y = v / h, r2 = x * x + y * y;
        if (r2 > 1 || r2 < .49 * state.hole * state.hole) return -1;
        double radius = Math.sqrt(r2);
        if (radius > .7 || state.hole > 0) {
            var point = frame.toWorld(u, v, 0);
            radius /= PortalNoise.edgeRadius(point.x(), point.y(), point.z(), state.seconds);
            if (radius > 1 || radius < state.hole) return -1;
        }
        int color = tint(radius, Math.atan2(y, x), state.spin, state.seconds, 12);
        if (PortalNoise.cell(i, j, (int) Math.floor(state.seconds * 1.43)) > .995) color = PALETTE[5];
        if (state.hole > 0 && radius - state.hole < .045)
            color = mix(PALETTE[5], PALETTE[3], (radius - state.hole) / .045);
        return state.red > 0 ? mix(color, 0xff3624, state.red) : color;
    }

    private static void vertex(Frame3D frame, double u, double v, double n) {
        var p = frame.toWorld(u, v, n);
        GL11.glVertex3d(p.x(), p.y(), p.z());
    }
}
