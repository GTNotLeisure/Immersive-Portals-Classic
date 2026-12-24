package dev.immersiveportals.classic.travel;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import net.minecraft.entity.player.EntityPlayerMP;

import dev.immersiveportals.classic.core.math.Vec3D;
import dev.immersiveportals.classic.core.math.Warp;

public class PlayerPath {

    private static final int LIMIT = 128;
    private double[] points = new double[12];
    private long[] revisions = new long[4];
    private boolean[] accepted = new boolean[4];
    private int tick, dimension, entityId, size;
    private double distance;
    private boolean overflow;
    private Vec3D lastStep = Vec3D.ZERO;
    private Vec3D[] mergedIncoming = new Vec3D[4];

    public void reset() {
        size = 0;
        distance = 0;
        overflow = false;
        lastStep = Vec3D.ZERO;
    }

    public void accept(EntityPlayerMP player, double x, double y, double z, int now, long revision) {
        if (size == 0 || tick != now || dimension != player.dimension || entityId != player.getEntityId()) {
            reset();
            tick = now;
            dimension = player.dimension;
            entityId = player.getEntityId();
        }
        if (overflow) return;
        double height = player.getEyeHeight();
        if (size == 0 || !endsAt(x, y + height, z)) {
            append(x, y + height, z, revision, false);
            lastStep = Vec3D.ZERO;
        }
        if (overflow) return;
        if (!endsAt(player.posX, player.posY + height, player.posZ))
            append(player.posX, player.posY + height, player.posZ, revision, true);
        lastStep = new Vec3D(player.posX - x, player.posY - y, player.posZ - z);
    }

    private boolean endsAt(double x, double y, double z) {
        int i = 3 * (size - 1);
        return points[i] == x && points[i + 1] == y && points[i + 2] == z;
    }

    private void append(double x, double y, double z, long revision, boolean packet) {
        Vec3D incoming = null;
        if (size > 0) {
            int previous = 3 * (size - 1);
            double dx = x - points[previous], dy = y - points[previous + 1], dz = z - points[previous + 2];
            distance += Math.sqrt(dx * dx + dy * dy + dz * dz);
            // Merge only forward collinear steps. A reversal can cross a gate and return to the same point.
            if (size > 1 && packet && accepted[size - 1] && revision == revisions[size - 1]) {
                double ax = points[previous] - points[previous - 3];
                double ay = points[previous + 1] - points[previous - 2];
                double az = points[previous + 2] - points[previous - 1];
                if (dx * ax + dy * ay + dz * az > 0 && Math.abs(dx * ay - dy * ax) < 1e-14
                    && Math.abs(dx * az - dz * ax) < 1e-14
                    && Math.abs(dy * az - dz * ay) < 1e-14) {
                    incoming = lastStep;
                    size--;
                }
            }
        }
        if (size == LIMIT) {
            overflow = true;
            return;
        }
        if (size == revisions.length) {
            points = Arrays.copyOf(points, points.length * 2);
            revisions = Arrays.copyOf(revisions, revisions.length * 2);
            accepted = Arrays.copyOf(accepted, revisions.length);
            mergedIncoming = Arrays.copyOf(mergedIncoming, revisions.length);
        }
        points[size * 3] = x;
        points[size * 3 + 1] = y;
        points[size * 3 + 2] = z;
        accepted[size] = packet;
        mergedIncoming[size] = incoming;
        revisions[size++] = revision;
    }

    public boolean current(EntityPlayerMP player, int now) {
        return size > 0 && tick == now
            && dimension == player.dimension
            && entityId == player.getEntityId()
            && (overflow || endsAt(player.posX, player.posY + player.getEyeHeight(), player.posZ));
    }

    public boolean within(double limit) {
        return !overflow && distance <= limit;
    }

    public int size() {
        return size;
    }

    public Vec3D point(int index) {
        return new Vec3D(points[index * 3], points[index * 3 + 1], points[index * 3 + 2]);
    }

    public long revision(int index) {
        return revisions[index];
    }

    /**
     * Only the movement within an accepted packet is eligible for an immediate return.
     */
    public boolean accepted(int index) {
        return index > 0 && index < size && accepted[index];
    }

    public Vec3D mergedIncoming(int index) {
        return index >= 0 && index < size ? mergedIncoming[index] : null;
    }

    public List<Vec3D> following(int index, Warp warp) {
        if (!accepted(index) || index + 1 == size) return List.of();
        var steps = new ArrayList<Vec3D>(size - index - 1);
        var previous = point(index);
        for (int i = index + 1; i < size && accepted[i] && revisions[i] == revisions[index]; i++) {
            var next = point(i);
            steps.add(warp.applyVector(next.sub(previous)));
            previous = next;
        }
        return steps;
    }

    public Vec3D velocity() {
        return lastStep;
    }
}
