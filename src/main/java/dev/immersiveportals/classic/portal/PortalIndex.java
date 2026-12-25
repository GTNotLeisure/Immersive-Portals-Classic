package dev.immersiveportals.classic.portal;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

import dev.immersiveportals.classic.api.PortalFace;
import dev.immersiveportals.classic.api.PortalGroup;
import dev.immersiveportals.classic.core.math.Box3D;
import dev.immersiveportals.classic.core.math.Vec3D;
import dev.immersiveportals.classic.core.plan.LoadPlan;
import dev.immersiveportals.classic.core.plan.PortalSource;
import dev.immersiveportals.classic.core.portal.GroupRole;
import dev.immersiveportals.classic.core.portal.PortalFlags;
import dev.immersiveportals.classic.core.portal.PortalSnapshot;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;

public class PortalIndex implements PortalSource {

    private final Map<UUID, PortalGroup> groups = new LinkedHashMap<>();
    private final Collection<PortalGroup> view = Collections.unmodifiableCollection(groups.values());
    private final Map<UUID, List<PortalFace>> members = new HashMap<>();
    private final Map<UUID, PortalFace> attached = new HashMap<>();
    private final Map<String, DimensionFaces> dimensions = new HashMap<>();
    private final Int2ObjectOpenHashMap<DimensionFaces> numbered = new Int2ObjectOpenHashMap<>();
    private final Int2ObjectOpenHashMap<WeatherGrid> weather = new Int2ObjectOpenHashMap<>();

    public record WeatherFace(PortalGroup group, PortalSnapshot surface, boolean outlet) {}

    public List<WeatherFace> weather(int dimension) {
        var grid = weather.get(dimension);
        return grid == null ? List.of() : grid.view;
    }

    public List<WeatherFace> weather(int dimension, int x, int z) {
        var grid = weather.get(dimension);
        return grid == null ? List.of() : grid.buckets.getOrDefault(LoadPlan.key(x >> 6, z >> 6), List.of());
    }

    private static class WeatherGrid {

        private final List<WeatherFace> entries = new ArrayList<>();
        private final List<WeatherFace> view = Collections.unmodifiableList(entries);
        private final Long2ObjectOpenHashMap<List<WeatherFace>> buckets = new Long2ObjectOpenHashMap<>();

        private void update(WeatherFace entry, boolean add) {
            var box = entry.surface()
                .bounds();
            for (int x = region(box.minX()); x <= region(box.maxX()); x++) {
                for (int z = region(box.minZ()); z <= region(box.maxZ()); z++) {
                    long key = LoadPlan.key(x, z);
                    var existing = buckets.get(key);
                    var bucket = new ArrayList<>(existing == null ? List.of() : existing);
                    if (add) bucket.add(entry);
                    else bucket.remove(entry);
                    if (bucket.isEmpty()) buckets.remove(key);
                    else buckets.put(key, List.copyOf(bucket));
                }
            }
        }
    }

    private void indexWeather(PortalFace face) {
        var portal = face.portal();
        if (!portal.hasFlag(PortalFlags.VISIBLE | PortalFlags.TELEPORTABLE | PortalFlags.INTERACTABLE)
            || (portal.flags() & (PortalFlags.CLOSING | PortalFlags.MIRROR | PortalFlags.PLAYER_SPECIFIC)) != 0
            || !portal.curved() && portal.frame()
                .normal()
                .y() <= 1e-8
            || !portal.warp()
                .applyDirection(Vec3D.UNIT_Y)
                .approxEquals(Vec3D.UNIT_Y, 1e-7))
            return;
        /*
         * Index the falling direction and its inverse separately so a one-way exit can receive precipitation.
         */
        addWeather(new WeatherFace(face.group(), portal, true));
        addWeather(new WeatherFace(face.group(), portal.reverse(portal.id()), false));
    }

    private void addWeather(WeatherFace entry) {
        int dimension = Integer.parseInt(
            entry.surface()
                .dimension());
        var grid = weather.get(dimension);
        if (grid == null) {
            grid = new WeatherGrid();
            weather.put(dimension, grid);
        }
        grid.entries.add(entry);
        grid.update(entry, true);
    }

    private void removeWeather(int dimension, PortalGroup group) {
        var grid = weather.get(dimension);
        if (grid == null) return;
        grid.entries.removeIf(entry -> {
            if (entry.group() != group) return false;
            grid.update(entry, false);
            return true;
        });
        if (grid.entries.isEmpty()) weather.remove(dimension);
    }

    private static class DimensionFaces {

        private final Long2ObjectOpenHashMap<List<PortalFace>> buckets = new Long2ObjectOpenHashMap<>();
        private Box3D bounds;
        private double halfX;
        private double halfZ;

        private void add(PortalFace face) {
            var box = face.portal()
                .bounds();
            var center = box.center();
            /*
             * Keep conservative margins until the last face leaves to avoid rescanning on every move.
             */
            bounds = bounds == null ? box : bounds.union(box);
            halfX = Math.max(halfX, Math.max(center.x() - box.minX(), box.maxX() - center.x()) + 1e-7);
            halfZ = Math.max(halfZ, Math.max(center.z() - box.minZ(), box.maxZ() - center.z()) + 1e-7);
            long key = cell(center);
            var bucket = buckets.get(key);
            if (bucket == null) {
                bucket = new ArrayList<>();
                buckets.put(key, bucket);
            }
            bucket.add(face);
        }

        private boolean nearby(Vec3D point, double radius) {
            return bounds.minX() <= point.x() + radius && bounds.maxX() >= point.x() - radius
                && bounds.minY() <= point.y() + radius
                && bounds.maxY() >= point.y() - radius
                && bounds.minZ() <= point.z() + radius
                && bounds.maxZ() >= point.z() - radius;
        }
    }

    public void put(PortalGroup group) {
        var faces = group.faces();
        remove(group.id());
        groups.put(group.id(), group);
        members.put(group.id(), faces);
        for (var face : faces) {
            indexWeather(face);
            if (group.attached()) attached.put(
                face.portal()
                    .id(),
                face);
            dimensions.computeIfAbsent(
                face.portal()
                    .dimension(),
                this::dimension)
                .add(face);
        }
    }

    private DimensionFaces dimension(String key) {
        var index = new DimensionFaces();
        numbered.put(Integer.parseInt(key), index);
        return index;
    }

    public boolean hasFaces(int dimension) {
        return numbered.containsKey(dimension);
    }

    public PortalGroup remove(UUID id) {
        var faces = members.remove(id);
        if (faces == null) return null;
        var group = groups.remove(id);
        removeWeather(group.dimension(), group);
        int target = Integer.parseInt(
            group.primary()
                .targetDimension());
        if (target != group.dimension()) removeWeather(target, group);
        for (var face : faces) {
            if (face.group()
                .attached())
                attached.remove(
                    face.portal()
                        .id());
            var dimension = face.portal()
                .dimension();
            var buckets = dimensions.get(dimension).buckets;
            long key = cell(
                face.portal()
                    .bounds()
                    .center());
            var bucket = buckets.get(key);
            bucket.remove(face);
            if (bucket.isEmpty()) buckets.remove(key);
            if (buckets.isEmpty()) {
                numbered.remove(Integer.parseInt(dimension));
                dimensions.remove(dimension);
            }
        }
        return group;
    }

    public void clear() {
        groups.clear();
        members.clear();
        attached.clear();
        dimensions.clear();
        numbered.clear();
        weather.clear();
    }

    public Collection<PortalGroup> groups() {
        return view;
    }

    public PortalFace attached(UUID surface) {
        return attached.get(surface);
    }

    public PortalGroup find(UUID id) {
        return groups.get(id);
    }

    /**
     * The list created by PortalGroup.faces is immutable. Never hand a replaced group its successor's geometry.
     */
    public List<PortalFace> faces(PortalGroup group) {
        return group != null && find(group.id()) == group ? members.get(group.id()) : List.of();
    }

    /**
     * Reuse the indexed snapshot when a tool carries a selection into a different dimension.
     */
    public PortalFace face(UUID id, GroupRole role) {
        var faces = members.get(id);
        if (faces != null) {
            for (var face : faces) if (face.role() == role) return face;
        }
        return null;
    }

    public List<PortalFace> nearby(int dimension, Vec3D center, double radius) {
        var index = numbered.get(dimension);
        if (index == null || !(radius >= 0) || !index.nearby(center, radius)) return List.of();
        var matches = new Matches(center, radius);
        visit(index, Box3D.around(center, radius, radius, radius), matches);
        return matches.result();
    }

    public List<PortalFace> facesIn(int dimension, Box3D area) {
        var index = numbered.get(dimension);
        if (index == null || !overlap(index.bounds, area)) return List.of();
        var matches = new Matches(null, 0);
        visit(index, area, matches);
        return matches.result();
    }

    /*
     * Opposite faces of the same opening have equal distance. Preserve index order.
     */
    private static class Matches implements Consumer<PortalFace> {

        private final Vec3D center;
        private final double radius;
        private PortalFace previous;
        private boolean accepted;
        private List<PortalFace> faces;

        private Matches(Vec3D center, double radius) {
            this.center = center;
            this.radius = radius;
        }

        @Override
        public void accept(PortalFace face) {
            if (center != null) {
                boolean paired = previous != null && previous.group() == face.group()
                    && (previous.role() == GroupRole.PRIMARY && face.role() == GroupRole.BACKFACE
                        || previous.role() == GroupRole.REVERSE && face.role() == GroupRole.REVERSE_BACKFACE);
                if (!paired) accepted = face.portal()
                    .withinDistance(center, radius);
                previous = face;
                if (!accepted) return;
            }
            if (faces == null) faces = new ArrayList<>(4);
            faces.add(face);
        }

        private List<PortalFace> result() {
            return faces == null ? List.of() : faces;
        }
    }

    @Override
    public Collection<PortalSnapshot> portalsIn(String dimension, Box3D area) {
        return portalsIn(dimension, area, null, null);
    }

    public Collection<PortalSnapshot> portalsIn(String dimension, Box3D area, UUID viewer,
        Consumer<PortalGroup> observer) {
        var index = dimensions.get(dimension);
        if (index == null || !overlap(index.bounds, area)) return List.of();
        var result = new ArrayList<PortalSnapshot>();
        visit(index, area, face -> {
            if (viewer == null || face.group()
                .visibleTo(viewer)) {
                result.add(face.portal());
                if (observer != null) observer.accept(face.group());
            }
        });
        return result;
    }

    private static void visit(DimensionFaces index, Box3D area, Consumer<PortalFace> visitor) {
        var buckets = index.buckets;
        int x0 = region(area.minX() - index.halfX), x1 = region(area.maxX() + index.halfX);
        int z0 = region(area.minZ() - index.halfZ), z1 = region(area.maxZ() + index.halfZ);
        if ((long) (x1 - x0 + 1) * (z1 - z0 + 1) > buckets.size()) {
            for (var bucket : buckets.values()) visitBucket(bucket, area, visitor);
            return;
        }
        for (int x = x0; x <= x1; x++) {
            for (int z = z0; z <= z1; z++) {
                var bucket = buckets.get(LoadPlan.key(x, z));
                if (bucket != null) visitBucket(bucket, area, visitor);
            }
        }
    }

    private static void visitBucket(List<PortalFace> bucket, Box3D area, Consumer<PortalFace> visitor) {
        for (var face : bucket) {
            if (overlap(
                face.portal()
                    .bounds(),
                area)) visitor.accept(face);
        }
    }

    private static boolean overlap(Box3D box, Box3D area) {
        return box.minX() <= area.maxX() && box.maxX() >= area.minX()
            && box.minY() <= area.maxY()
            && box.maxY() >= area.minY()
            && box.minZ() <= area.maxZ()
            && box.maxZ() >= area.minZ();
    }

    private static long cell(Vec3D center) {
        return LoadPlan.key(region(center.x()), region(center.z()));
    }

    private static int region(double coordinate) {
        return (int) Math.floor(coordinate) >> 6;
    }
}
