package dev.immersiveportals.classic.client.render;

import static dev.immersiveportals.classic.client.render.PortalNoise.smooth;

import java.util.Arrays;
import java.util.BitSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.BiConsumer;

import net.minecraft.client.Minecraft;

import org.joml.Vector4f;

import dev.immersiveportals.classic.api.client.RenderViews;
import dev.immersiveportals.classic.core.geom.FramelessShape;
import dev.immersiveportals.classic.core.math.Frame3D;
import dev.immersiveportals.classic.core.math.Vec3D;
import dev.immersiveportals.classic.core.portal.PortalSnapshot;

public class FramelessSurface {

    private record View(PortalSnapshot face, List<UUID> path, boolean reversed) {}

    private static final Map<View, FramelessSurface> SURFACES = new LinkedHashMap<>(16, .75F, true);
    private static final int CACHE_LIMIT = 32;
    private static final BitSet HORIZONTAL = new BitSet();
    private static final BitSet VERTICAL = new BitSet();
    private static final double CELL = 1.0 / 16;
    private static final int PATCH_CELLS = 4;
    private static final double EYE_BIAS = 1.0 / 16384;
    private static final double OPEN_ON = .985;
    private static final double OPEN_OFF = .80;
    private static final double OMEGA_OPEN = 11.5;
    private static final double OMEGA_CLOSE = 7.5;
    private static final double OMEGA_GLITCH = 5.5;
    private static final double LOOKAHEAD = 0.6;
    private static final double LOOKAHEAD_STOP = 0.5;
    private static double seconds;
    private static double focal;
    private static double horizon;
    private static long frameId;
    private static Vec3D velocity = Vec3D.ZERO;
    private static String world;

    private float[] quads = new float[3 * 512];
    private Vec3D relative;
    private Vec3D normal;
    private boolean root;
    private double[] lower = new double[0];
    private double[] upper = new double[0];
    private int count;
    private Vec3D camera;
    private long built;
    private long generation;
    private double openness;
    private double openVelocity;
    private double sampleTime = -1;
    private boolean active;
    private boolean inverted;
    private double side = 1;

    private Frame3D frame;
    private FramelessShape door;
    private Vec3D eye;
    private double distance;
    private double bubble;
    private double shell;
    private double rippleU;
    private double rippleV;
    private double wave;
    private double spread;
    private double fragments;
    private int fragmentTick;
    private double crossing;
    private double maxRadiusSquared;
    private double reveal = 1;

    public static void begin(Minecraft mc, float partialTicks) {
        var viewer = mc.renderViewEntity;
        seconds = (viewer.ticksExisted + (double) partialTicks) * .05;
        velocity = new Vec3D(
            viewer.posX - viewer.lastTickPosX,
            viewer.posY - viewer.lastTickPosY,
            viewer.posZ - viewer.lastTickPosZ);
        world = Integer.toString(mc.theWorld.provider.dimensionId);
        horizon = Math.max(12, mc.gameSettings.renderDistanceChunks * 16 - 8);
        focal = mc.displayHeight * .5 / Math.tan(Math.toRadians(mc.gameSettings.fovSetting) * .5);
        frameId++;
        var entries = SURFACES.values()
            .iterator();
        while (entries.hasNext()) {
            var surface = entries.next();
            if (frameId - surface.built < 20 && SURFACES.size() <= CACHE_LIMIT) break;
            entries.remove();
        }
    }

    public static void clear() {
        SURFACES.clear();
        PortalSurface.clearProjections();
    }

    public static FramelessSurface of(PortalSnapshot portal, Vec3D camera, boolean reverse) {
        var view = new View(portal, RenderViews.path(), reverse);
        var surface = SURFACES.computeIfAbsent(view, unused -> new FramelessSurface());
        if (surface.built != frameId || !camera.equals(surface.camera)) {
            surface.root = view.path()
                .isEmpty();
            surface.build(portal, camera, reverse);
        }
        return surface;
    }

    public long generation() {
        return generation;
    }

    public int size() {
        return count;
    }

    public double interference() {
        if (reveal < 1 || distance <= 1 || openness < .02 || openness >= .985) return 0;
        return smooth((distance - 1) / 2) * Math.sin(Math.PI * openness);
    }

    public Vec3D vertex(int index) {
        int offset = index * 3;
        return camera.add(quads[offset], quads[offset + 1], quads[offset + 2]);
    }

    public void project(int index, PortalCamera observer, boolean deferred, Vector4f result) {
        int offset = index * 3;
        observer.projectRelative(quads[offset], quads[offset + 1], quads[offset + 2], deferred, result);
    }

    /**
     * Cancel shared edges per cell so T junctions leave no interior lines.
     */
    public void boundary(BiConsumer<Vec3D, Vec3D> draw) {
        if (count == 0) return;
        double x = phase(rippleU) - Math.floor(-door.radiusU() * 16 + phase(rippleU));
        double y = phase(rippleV) - Math.floor(door.bottom() * 16 + phase(rippleV));
        int width = (int) Math.ceil(door.radiusU() * 16 + x) + 1;
        int height = (int) Math.ceil(door.radiusV() * 16 + y) + 1;
        HORIZONTAL.clear();
        VERTICAL.clear();
        for (int pass = 0; pass < 2; pass++) {
            for (int i = 0; i < count; i += 4) {
                int left = (int) Math.round(cell(i, frame.axisU(), x));
                int right = (int) Math.round(cell(i + 2, frame.axisU(), x));
                double lo = cell(i, frame.axisV(), y);
                double hi = cell(i + 2, frame.axisV(), y);
                /*
                 * Only the ground and the top of the aperture can end inside a cell.
                 */
                int bottom = Math.max(0, (int) Math.floor(lo + .001));
                int top = Math.min(height - 1, (int) Math.ceil(hi - .001));
                if (right <= left || top <= bottom) continue;
                if (pass == 0) {
                    HORIZONTAL.flip(bottom * width + left, bottom * width + right);
                    HORIZONTAL.flip(top * width + left, top * width + right);
                    VERTICAL.flip(left * height + bottom, left * height + top);
                    VERTICAL.flip(right * height + bottom, right * height + top);
                } else {
                    edge(HORIZONTAL, bottom * width, left, right, i, i + 1, left, right, draw);
                    edge(HORIZONTAL, top * width, left, right, i + 3, i + 2, left, right, draw);
                    edge(VERTICAL, left * height, bottom, top, i, i + 3, lo, hi, draw);
                    edge(VERTICAL, right * height, bottom, top, i + 1, i + 2, lo, hi, draw);
                }
            }
        }
    }

    private double cell(int index, Vec3D axis, double offset) {
        int p = 3 * index;
        return offset + ((quads[p] - relative.x()) * axis.x() + (quads[p + 1] - relative.y()) * axis.y()
            + (quads[p + 2] - relative.z()) * axis.z()) * 16;
    }

    private void edge(BitSet mask, int base, int start, int end, int first, int last, double low, double high,
        BiConsumer<Vec3D, Vec3D> draw) {
        int cursor = mask.nextSetBit(base + start);
        if (cursor < 0 || cursor >= base + end || high <= low) return;
        var a = vertex(first);
        var b = vertex(last);
        while (cursor >= 0 && cursor < base + end) {
            int stop = Math.min(base + end, mask.nextClearBit(cursor));
            var from = cursor == base + start ? a : a.lerp(b, (cursor - base - low) / (high - low));
            var to = stop == base + end ? b : a.lerp(b, (stop - base - low) / (high - low));
            draw.accept(from, to);
            cursor = mask.nextSetBit(stop);
        }
    }

    private void updateRange(PortalSnapshot portal, Vec3D observer) {
        double radius = Math.max(door.radiusU(), door.radiusV());
        double far, near;
        if (door.range() == FramelessShape.LONG_RANGE) {
            far = Math.max(12, Math.min(horizon, 2 * radius * focal / 12));
            near = Math.min(far - 4, Math.max(8, Math.min(far - 24, 2 * radius * focal / 32)));
        } else {
            near = Math.max(1.5, door.range() * (5.0 / 6) + radius - 5);
            far = Math.max(near + 2, door.range() * 4 + radius - 5);
        }
        var focus = frame.origin();
        double range = focus.distanceTo(observer);
        if (root && portal.dimension()
            .equals(world)) {
            Vec3D speedPerSec = velocity.mul(20.0);
            if (speedPerSec.lengthSquared() < 10000.0) {
                double approach = -speedPerSec.dot(normal) * side;
                if (approach > 0 && distance > LOOKAHEAD_STOP) {
                    double lead = Math.min(LOOKAHEAD, (distance - LOOKAHEAD_STOP) / approach);
                    range = Math.min(range, focus.distanceTo(observer.addScaled(speedPerSec, lead)));
                }
            }
            if (portal.targetDimension()
                .equals(world))
                range = Math.min(
                    range,
                    observer.distanceTo(
                        portal.warp()
                            .applyPoint(focus)));
        }
        double score = smooth((far - range) / (far - near));
        double relative = normalized(eye.x(), eye.y());
        boolean close = relative <= 1.45 * 1.45 && distance < Math.max(1, door.radiusN() * 1.45);
        if (score >= OPEN_ON || close) active = true;
        else if (score < OPEN_OFF) active = false;
        double goal = active ? 1.0 : score;
        double dt = seconds - sampleTime;
        if (sampleTime < 0 || dt < 0 || dt > .5 || close) {
            openness = goal;
            openVelocity = 0;
        } else if (dt > 0) {
            double omega = active ? OMEGA_OPEN : (goal > openness ? OMEGA_GLITCH : OMEGA_CLOSE);
            double exp = Math.exp(-omega * dt);
            double diff = openness - goal;
            double v = (openVelocity + omega * diff) * dt;
            openness = Math.max(0, Math.min(1, goal + (diff + v) * exp));
            openVelocity = (openVelocity - omega * v) * exp;
        }
        sampleTime = seconds;
        spread = smooth((openness - .55) / .45);
        fragments = .30 * Math.min(1, openness / .55) * (1 - spread);
    }

    private double normalized(double u, double v) {
        double x = u / door.radiusU(), y = v / door.radiusV();
        return x * x + y * y;
    }

    private void build(PortalSnapshot portal, Vec3D observer, boolean reverse) {
        camera = observer;
        inverted = reverse;
        built = frameId;
        generation++;
        count = 0;
        door = (FramelessShape) portal.shape();
        var bounds = door.bounds();
        frame = portal.frame()
            .movedTo(portal.surfacePoint(bounds.centerU(), bounds.centerV()));
        relative = frame.origin()
            .sub(observer);
        normal = frame.normal();
        eye = frame.toLocal(observer);
        distance = Math.abs(eye.z());
        if (distance > EYE_BIAS) side = Math.signum(eye.z());
        updateRange(portal, observer);
        if (openness < .001) return;
        double radial = Math.sqrt(normalized(eye.x(), eye.y()));
        double z = distance / Math.max(.001, door.radiusN());
        double grazing = distance / Math.max(1e-5, eye.length());
        double tilt = smooth((grazing - .20) / .25);
        double distant = smooth((Math.hypot(radial, z) - 1) * 4);
        bubble = tilt * distant;
        shell = (1 - tilt) * distant;
        rippleU = frame.origin()
            .dot(frame.axisU());
        rippleV = frame.origin()
            .dot(frame.axisV());
        wave = (1 - smooth((distance - 1) / 3)) * (1 - smooth((radial - .85) / .15));
        if (!door.mounted() && grazing > .45) fragments *= .07;
        reveal = FormationEffects.reveal(portal, distance, radial);
        if (reveal <= 0) return;
        spread *= reveal;
        fragments *= reveal;
        fragmentTick = (int) Math.floor(seconds * 14);
        crossing = 1 - smooth(distance * 2);
        double largest = 1 + (FramelessShape.ADMISSION - 1) * crossing;
        maxRadiusSquared = Math.nextUp(largest * largest);
        rasterize();
    }

    private void rasterize() {
        double phaseU = phase(rippleU), phaseV = phase(rippleV);
        double rx = door.radiusU(), ry = door.radiusV();
        int left = (int) Math.floor(-rx * 16 + phaseU);
        int right = (int) Math.ceil(rx * 16 + phaseU);
        int first = (int) Math.floor(door.bottom() * 16 + phaseV);
        int last = (int) Math.ceil(ry * 16 + phaseV);
        double smallest = .70 + (FramelessShape.ADMISSION - .70) * crossing;
        double solid = smallest * smallest * spread * spread;
        boolean flat = door.mounted() || inverted || distance <= EYE_BIAS || wave + bubble + shell <= .001;
        int base = Math.floorDiv(left, PATCH_CELLS) * PATCH_CELLS;
        int columns = Math.floorDiv(right - base, PATCH_CELLS) + 2;
        if (!flat && columns > lower.length) {
            lower = new double[columns];
            upper = new double[columns];
        }
        double xBase = (base - phaseU) * CELL;
        if (flat) {
            for (int j = first; j < last; j++) {
                double y0 = Math.max(door.bottom(), (j - phaseV) * CELL);
                double y1 = Math.min(ry, (j + 1 - phaseV) * CELL);
                row(j, left, right, base, xBase, y0, y1, -1, -1, solid);
            }
            return;
        }

        // All four edges interpolate between the same patch corners, including partial rows at ground level.
        double bottom = door.bottom();
        line(lower, columns, xBase, bottom);
        for (int j = first; j < last;) {
            int end = Math.min(last, (Math.floorDiv(j, PATCH_CELLS) + 1) * PATCH_CELLS);
            double top = Math.min(ry, (end - phaseV) * CELL);
            line(upper, columns, xBase, top);
            double latitude = Math.max(Math.abs(bottom), Math.abs(top)) / ry;
            double extent = rx * Math.sqrt(Math.max(0, solid - latitude * latitude));
            int start = Math.max(left, base + PATCH_CELLS * (int) Math.ceil((-extent - xBase) / (CELL * PATCH_CELLS)));
            int stop = Math.min(right, base + PATCH_CELLS * (int) Math.floor((extent - xBase) / (CELL * PATCH_CELLS)));
            // A whole interior patch costs two triangles. Only the irregular boundary needs individual cells.
            for (int i = start; i < stop; i += PATCH_CELLS) {
                append(i - base, i + PATCH_CELLS - base, xBase, bottom, top, 0, 1);
            }
            for (int k = j; k < end; k++) {
                double y0 = Math.max(bottom, (k - phaseV) * CELL);
                double y1 = Math.min(top, (k + 1 - phaseV) * CELL);
                double t0 = (y0 - bottom) / (top - bottom), t1 = (y1 - bottom) / (top - bottom);
                if (start >= stop) row(k, left, right, base, xBase, y0, y1, t0, t1, solid);
                else {
                    row(k, left, start, base, xBase, y0, y1, t0, t1, solid);
                    row(k, stop, right, base, xBase, y0, y1, t0, t1, solid);
                }
            }
            bottom = top;
            j = end;
            var swap = lower;
            lower = upper;
            upper = swap;
        }
    }

    private void row(int j, int start, int end, int base, double xBase, double y0, double y1, double t0, double t1,
        double solid) {
        double v = (y0 + y1) * .5;
        double height = v / door.radiusV();
        double span = door.radiusU() * Math.sqrt(Math.max(0, 1 - height * height));
        int from = Math.max(start, base + (int) Math.floor((-span - xBase) / CELL));
        int limit = Math.min(end, base + (int) Math.ceil((span - xBase) / CELL));
        int run = Integer.MIN_VALUE;
        for (int i = from; i <= limit; i++) {
            double u = xBase + (i - base + .5) * CELL;
            double x = u / door.radiusU();
            double radial = x * x + height * height;
            boolean covered = i < limit && radial < 1 && (radial < solid || occupies(i, j, u, v, radial));
            if (run != Integer.MIN_VALUE && (!covered || t0 >= 0 && i % PATCH_CELLS == 0)) {
                append(run - base, i - base, xBase, y0, y1, t0, t1);
                run = Integer.MIN_VALUE;
            }
            if (covered && run == Integer.MIN_VALUE) run = i;
        }
    }

    private static double phase(double coordinate) {
        return coordinate * 16 - Math.floor(coordinate * 16);
    }

    private boolean occupies(int i, int j, double u, double v, double radial) {
        if (radial > maxRadiusSquared) return false;
        boolean fragment = fragments > .0005 && PortalNoise.cell(i >> 2, j >> 2, fragmentTick) < fragments;
        if (!fragment && radial > maxRadiusSquared * spread * spread) return false;
        var origin = frame.origin();
        var a = frame.axisU();
        var b = frame.axisV();
        double r = PortalNoise.edgeRadius(
            origin.x() + a.x() * u + b.x() * v,
            origin.y() + a.y() * u + b.y() * v,
            origin.z() + a.z() * u + b.z() * v,
            seconds);
        // Keep collision and visible boundaries together at the point where a body crosses.
        r += (FramelessShape.ADMISSION - r) * crossing;
        return radial <= r * r * spread * spread || fragment && radial <= r * r;
    }

    private void line(double[] row, int columns, double xBase, double y) {
        for (int i = 0; i < columns; i++) row[i] = depth(xBase + i * PATCH_CELLS * CELL, y);
    }

    private double eyeBias() {
        return Math.max(0, EYE_BIAS - side * eye.z());
    }

    private double sample(int cell, double y) {
        if (y < 0) return -side * eyeBias();
        int column = cell / PATCH_CELLS;
        double x = (double) (cell % PATCH_CELLS) / PATCH_CELLS;
        double lo = lower[column] + x * (lower[column + 1] - lower[column]);
        double hi = upper[column] + x * (upper[column + 1] - upper[column]);
        return lo + y * (hi - lo);
    }

    private void append(int first, int end, double xBase, double y0, double y1, double t0, double t1) {
        if ((count + 4) * 3 > quads.length) quads = Arrays.copyOf(quads, quads.length * 2);
        double x0 = xBase + first * CELL, x1 = xBase + end * CELL;
        vertex(x0, y0, sample(first, t0));
        vertex(x1, y0, sample(end, t0));
        vertex(x1, y1, sample(end, t1));
        vertex(x0, y1, sample(first, t1));
    }

    private void vertex(double u, double v, double depth) {
        int offset = 3 * count++;
        var a = frame.axisU();
        var b = frame.axisV();
        quads[offset] = (float) (relative.x() + a.x() * u + b.x() * v + normal.x() * depth);
        quads[offset + 1] = (float) (relative.y() + a.y() * u + b.y() * v + normal.y() * depth);
        quads[offset + 2] = (float) (relative.z() + a.z() * u + b.z() * v + normal.z() * depth);
    }

    private double depth(double u, double v) {
        double bias = eyeBias();
        double radial = Math.sqrt(normalized(u, v));
        double rimFade = 1 - smooth((radial - .70) / .20);
        if (!door.centered()) rimFade *= smooth((v - door.bottom()) * 8);
        if (rimFade <= 0) return -side * bias;
        double depth = 0;
        if (bubble + shell > .001) {
            double ripple = PortalNoise.field((rippleU + u) * 1.33, (rippleV + v) * 1.33, seconds * .30) * 2 - 1;
            double cap = door.radiusN() * Math.sqrt(Math.max(0, 1 - radial * radial));
            depth = ((.3125 + .125 * ripple) * shell + (cap + .5 * ripple) * bubble)
                * door.depthFactor(v / door.radiusV());
        }
        if (wave > .001) {
            double dx = u - eye.x(), dy = v - eye.y(), length = Math.hypot(dx, dy);
            if (length > .0001) {
                double a = dx / length, b = dy / length;
                double angular = 2 * (.55 * PortalNoise.field(a * 2, b * 2, .25 * seconds)
                    + .45 * PortalNoise.field(a * 7, b * 7, .5 * seconds)) - 1;
                depth += Math.min(length * .30, .50) * angular * wave;
            }
        }
        // Anchor the silhouette and never let the crossing surface reverse through the camera.
        depth = Math.max(-.8 * distance, depth * rimFade * smooth(distance * 32));
        return -side * (depth + bias);
    }
}
