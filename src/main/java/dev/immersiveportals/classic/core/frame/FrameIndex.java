// Adapted for Minecraft 1.7.10 from Immersive Portals Reforged. See META-INF/NOTICE.
package dev.immersiveportals.classic.core.frame;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Predicate;

import dev.immersiveportals.classic.core.geom.CellMask2D;
import dev.immersiveportals.classic.core.math.Vec3D;

public class FrameIndex {

    private static final int REGION_SHIFT = 6;

    public record Entry(UUID id, String recipe, FrameScan scan, long signature) {

        public Vec3D center() {
            return scan.center();
        }
    }

    private final Map<String, Map<Long, List<Entry>>> byDimension = new HashMap<>();
    private final Map<UUID, String> dimensionOf = new HashMap<>();

    public void add(String dimension, Entry entry) {
        remove(entry.id());
        Vec3D c = entry.center();
        byDimension.computeIfAbsent(dimension, k -> new HashMap<>())
            .computeIfAbsent(regionKey(c.x(), c.z()), k -> new ArrayList<>())
            .add(entry);
        dimensionOf.put(entry.id(), dimension);
    }

    public boolean remove(UUID id) {
        String dim = dimensionOf.remove(id);
        if (dim == null) {
            return false;
        }
        Map<Long, List<Entry>> regions = byDimension.get(dim);
        if (regions == null) {
            return false;
        }
        boolean[] removed = { false };
        regions.values()
            .removeIf(list -> {
                removed[0] |= list.removeIf(
                    e -> e.id()
                        .equals(id));
                return list.isEmpty();
            });
        return removed[0];
    }

    public Collection<Entry> all(String dimension) {
        List<Entry> out = new ArrayList<>();
        Map<Long, List<Entry>> regions = byDimension.get(dimension);
        if (regions != null) {
            regions.values()
                .forEach(out::addAll);
        }
        return out;
    }

    public int size() {
        return dimensionOf.size();
    }

    public Optional<Entry> nearest(String dimension, Vec3D pos, double radius, Predicate<Entry> filter) {
        Map<Long, List<Entry>> regions = byDimension.get(dimension);
        if (regions == null) {
            return Optional.empty();
        }
        int r0x = floorShift(pos.x() - radius), r1x = floorShift(pos.x() + radius);
        int r0z = floorShift(pos.z() - radius), r1z = floorShift(pos.z() + radius);
        Entry best = null;
        double bestD = radius * radius;
        for (int rx = r0x; rx <= r1x; rx++) {
            for (int rz = r0z; rz <= r1z; rz++) {
                List<Entry> list = regions.get(key(rx, rz));
                if (list == null) {
                    continue;
                }
                for (Entry e : list) {
                    double d = e.center()
                        .distanceSquaredTo(pos);
                    if (d <= bestD && filter.test(e)) {
                        bestD = d;
                        best = e;
                    }
                }
            }
        }
        return Optional.ofNullable(best);
    }

    public static long signatureOf(FrameTemplate t) {
        long best = Long.MAX_VALUE;
        var m = t.interior();
        for (int i = 0; i < 4; i++) {
            best = Math.min(best, maskHash(m));
            best = Math.min(best, maskHash(m.mirroredU()));
            m = m.rotatedCcw();
        }
        return best;
    }

    private static long maskHash(CellMask2D m) {
        long h = 1469598103934665603L;
        h = (h ^ m.width()) * 1099511628211L;
        h = (h ^ m.height()) * 1099511628211L;
        for (int y = 0; y < m.height(); y++) {
            for (int x = 0; x < m.width(); x++) {
                h = (h ^ (m.get(x, y) ? 1 : 0)) * 1099511628211L;
            }
        }
        return h;
    }

    private static long regionKey(double x, double z) {
        return key(floorShift(x), floorShift(z));
    }

    private static int floorShift(double v) {
        return (int) Math.floor(v) >> REGION_SHIFT;
    }

    private static long key(int rx, int rz) {
        return ((long) rx << 32) | (rz & 0xFFFFFFFFL);
    }
}
