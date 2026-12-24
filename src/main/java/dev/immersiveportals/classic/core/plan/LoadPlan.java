// Adapted for Minecraft 1.7.10 from Immersive Portals Reforged. See META-INF/NOTICE.
package dev.immersiveportals.classic.core.plan;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import dev.immersiveportals.classic.core.math.Box3D;
import dev.immersiveportals.classic.core.math.Plane3D;
import dev.immersiveportals.classic.core.math.Vec3D;

public class LoadPlan {

    private final Map<String, Map<Long, Integer>> chunks = new LinkedHashMap<>();
    private final Map<String, Map<Long, Focus>> focuses = new HashMap<>();
    private final Map<String, Long> firstFocus = new HashMap<>();
    private int size;

    private static class Focus {

        private final List<Plane3D> planes = new ArrayList<>(1);
        private int radius;
        private int height;
    }

    public static long key(int chunkX, int chunkZ) {
        return ((long) chunkX << 32) | (chunkZ & 0xFFFFFFFFL);
    }

    public static int keyX(long key) {
        return (int) (key >> 32);
    }

    public static int keyZ(long key) {
        return (int) key;
    }

    public boolean add(String dimension, int chunkX, int chunkZ, int level, int cap) {
        Map<Long, Integer> dim = chunks.computeIfAbsent(dimension, k -> new LinkedHashMap<>());
        long k = key(chunkX, chunkZ);
        Integer old = dim.get(k);
        if (old == null) {
            if (size >= cap) {
                return false;
            }
            dim.put(k, level);
            size++;
        } else if (level < old) {
            dim.put(k, level);
        }
        return true;
    }

    public void addDisc(String dimension, double blockX, double blockZ, int radiusChunks, int level, int cap) {
        addDisc(dimension, blockX, blockZ, radiusChunks, level, cap, null);
    }

    public void addDisc(String dimension, double blockX, double blockZ, int radiusChunks, int level, int cap,
        Plane3D exit) {
        addDisc(dimension, new Vec3D(blockX, 64, blockZ), radiusChunks, level, cap, exit);
    }

    public void addDisc(String dimension, Vec3D center, int radiusChunks, int level, int cap, Plane3D exit) {
        int cx = (int) Math.floor(center.x()) >> 4;
        int cz = (int) Math.floor(center.z()) >> 4;
        var focus = focuses.computeIfAbsent(dimension, k -> new HashMap<>())
            .computeIfAbsent(key(cx, cz), k -> new Focus());
        if (focus.planes.isEmpty()) focus.height = Math.max(0, Math.min(15, (int) Math.floor(center.y()) >> 4));
        focus.radius = Math.max(focus.radius, radiusChunks);
        focus.planes.add(exit);
        firstFocus.putIfAbsent(dimension, key(cx, cz));
        int r2 = radiusChunks * radiusChunks;
        for (int ring = 0; ring <= radiusChunks; ring++) {
            for (int dx = -ring; dx <= ring; dx++) {
                int stride = Math.abs(dx) == ring ? 1 : 2 * ring;
                for (int dz = -ring; dz <= ring; dz += stride) {
                    if (dx * dx + dz * dz > r2) continue;
                    if (!add(dimension, cx + dx, cz + dz, level, cap)) {
                        return;
                    }
                }
            }
        }
    }

    public boolean nearFocus(String dimension, int chunkX, int chunkZ, int radius) {
        var centres = focuses.get(dimension);
        if (centres == null) {
            return false;
        }
        for (long c : centres.keySet()) {
            if (Math.abs(keyX(c) - chunkX) <= radius && Math.abs(keyZ(c) - chunkZ) <= radius) {
                return true;
            }
        }
        return false;
    }

    public Set<Long> focusesOf(String dimension) {
        var centres = focuses.get(dimension);
        return centres == null ? Set.of() : Collections.unmodifiableSet(centres.keySet());
    }

    public int radiusOf(String dimension, long key) {
        var centers = focuses.get(dimension);
        var focus = centers == null ? null : centers.get(key);
        return focus == null ? 0 : focus.radius;
    }

    public int sectionOf(String dimension, long key) {
        var centers = focuses.get(dimension);
        var focus = centers == null ? null : centers.get(key);
        return focus == null ? 4 : focus.height;
    }

    /**
     * Several portals can emerge in the same column, including on opposite sides of a two-sided exit.
     */
    public boolean behindExit(String dimension, long focus, Box3D column) {
        var centres = focuses.get(dimension);
        var center = centres == null ? null : centres.get(focus);
        if (center == null) return false;
        for (var plane : center.planes) {
            if (plane == null || column.sideOf(plane) != Box3D.PlaneSide.BACK) return false;
        }
        return true;
    }

    public Long firstFocus(String dimension) {
        return firstFocus.get(dimension);
    }

    public boolean contains(String dimension, int chunkX, int chunkZ) {
        Map<Long, Integer> dim = chunks.get(dimension);
        return dim != null && dim.containsKey(key(chunkX, chunkZ));
    }

    public int levelOf(String dimension, int chunkX, int chunkZ) {
        Map<Long, Integer> dim = chunks.get(dimension);
        if (dim == null) {
            return -1;
        }
        Integer l = dim.get(key(chunkX, chunkZ));
        return l == null ? -1 : l;
    }

    public Set<String> dimensions() {
        return Collections.unmodifiableSet(chunks.keySet());
    }

    public Set<Long> chunksOf(String dimension) {
        Map<Long, Integer> dim = chunks.get(dimension);
        return dim == null ? Set.of() : Collections.unmodifiableSet(dim.keySet());
    }

    public int size() {
        return size;
    }

    public Map<String, Set<Long>> minus(LoadPlan other) {
        Map<String, Set<Long>> out = new HashMap<>();
        for (Map.Entry<String, Map<Long, Integer>> e : chunks.entrySet()) {
            Set<Long> theirs = other.chunksOf(e.getKey());
            Set<Long> diff = new HashSet<>();
            for (Long k : e.getValue()
                .keySet()) {
                if (!theirs.contains(k)) {
                    diff.add(k);
                }
            }
            if (!diff.isEmpty()) {
                out.put(e.getKey(), diff);
            }
        }
        return out;
    }
}
