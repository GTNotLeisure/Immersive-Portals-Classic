package dev.immersiveportals.classic.client;

import java.lang.ref.WeakReference;
import java.util.UUID;

import net.minecraft.world.World;

import dev.immersiveportals.classic.client.render.PortalWorldUpdates;
import dev.immersiveportals.classic.core.math.Vec3D;
import dev.immersiveportals.classic.core.portal.GroupRole;
import dev.immersiveportals.classic.frameless.DoorCandidates;
import dev.immersiveportals.classic.frameless.DoorFootprint;
import dev.immersiveportals.classic.frameless.DoorSettings;
import dev.immersiveportals.classic.frameless.DoorSite;

public class DoorPlacementWatch implements AutoCloseable {

    protected static final int PLACEMENT_RADIUS = 16;
    private final WeakReference<World> source;
    private final PortalWorldUpdates updates;
    private volatile Area area;

    private static class Area {

        private final DoorSite site;
        private final Vec3D center;
        private final int radius;
        private final int minX, minY, minZ, maxX, maxY, maxZ;
        private final long[] revisions;
        private volatile boolean dirty;

        private Area(World world, DoorSite site, DoorSettings settings, boolean centered, boolean launcher) {
            this.site = site;
            center = site.frame(settings, centered)
                .origin();
            boolean search = launcher && !site.floating();
            radius = search ? LauncherPreview.SEARCH_RADIUS : PLACEMENT_RADIUS;
            var footprint = new DoorFootprint(site, settings, centered);
            /*
             * Include one neighbor beyond the backing layer for connected shapes.
             */
            int margin = 1 + (search ? DoorCandidates.SHOT_RADIUS : 0);
            int vertical = 1 + (search ? DoorCandidates.shotVertical(site) : 0) + (site.horizontal() ? 1 : 0);
            int rx = footprint.radiusX(1) + margin;
            int rz = footprint.radiusZ(1) + margin;
            minX = site.x() - rx;
            maxX = site.x() + rx;
            minZ = site.z() - rz;
            maxZ = site.z() + rz;
            minY = Math.max(0, footprint.minY() - vertical);
            maxY = Math.min(255, footprint.minY() + vertical + footprint.height() - 1);
            if (world instanceof RemoteBlocks remote) {
                revisions = new long[((maxX >> 4) - (minX >> 4) + 1) * ((maxY >> 4) - (minY >> 4) + 1)
                    * ((maxZ >> 4) - (minZ >> 4) + 1)];
                sections(remote, true);
            } else revisions = null;
        }

        private boolean sections(RemoteBlocks remote, boolean capture) {
            int index = 0;
            for (int x = minX >> 4; x <= maxX >> 4; x++) {
                for (int z = minZ >> 4; z <= maxZ >> 4; z++) {
                    int pending = remote.hasColumn(x, z) ? remote.pendingSections(x, z) : -1;
                    for (int y = minY >> 4; y <= maxY >> 4; y++) {
                        /*
                         * Loaded air has revision zero. An absent section must remain distinct.
                         */
                        long version = (pending & 1 << y) == 0 ? remote.revision(x, y, z) : Long.MIN_VALUE;
                        if (capture) revisions[index] = version;
                        else if (revisions[index] != version) return false;
                        index++;
                    }
                }
            }
            return true;
        }
    }

    protected DoorPlacementWatch(World world) {
        source = new WeakReference<>(world);
        updates = world instanceof RemoteBlocks ? null : new PortalWorldUpdates(this::changed, false);
        if (updates != null) world.addWorldAccess(updates);
    }

    protected World world() {
        return source.get();
    }

    protected Vec3D sample(DoorSite site, DoorSettings settings, boolean centered, boolean launcher) {
        area = new Area(world(), site, settings, centered, launcher);
        return area.center;
    }

    protected boolean dirty() {
        var sample = area;
        return sample != null && sample.dirty;
    }

    protected boolean current() {
        var sample = area;
        if (sample == null || sample.dirty) return false;
        var world = world();
        return world != null && (!(world instanceof RemoteBlocks remote) || sample.sections(remote, false));
    }

    private void changed(int x0, int y0, int z0, int x1, int y1, int z1) {
        /*
         * A worker may invalidate only the area it observed.
         */
        var sample = area;
        if (sample != null && !sample.dirty
            && x1 >= sample.minX
            && x0 <= sample.maxX
            && y1 >= sample.minY
            && y0 <= sample.maxY
            && z1 >= sample.minZ
            && z0 <= sample.maxZ) sample.dirty = true;
    }

    protected void portal(UUID group) {
        var sample = area;
        if (sample == null || sample.dirty) return;
        String dimension = Integer.toString(sample.site.dimension());
        for (var role : GroupRole.values()) {
            var face = ClientPortals.face(group, role);
            if (face != null && dimension.equals(
                face.portal()
                    .dimension())
                && face.portal()
                    .distanceTo(sample.center) <= sample.radius) {
                sample.dirty = true;
                return;
            }
        }
    }

    protected void waiting(DoorSite site, DoorFootprint footprint) {
        var sample = area;
        if (sample != null && sample.site.dimension() == site.dimension()) {
            int rx = footprint.radiusX(1), rz = footprint.radiusZ(1);
            changed(
                site.x() - rx,
                footprint.minY() - 1,
                site.z() - rz,
                site.x() + rx,
                footprint.minY() + footprint.height(),
                site.z() + rz);
        }
    }

    @Override
    public void close() {
        area = null;
        var world = world();
        if (world != null && updates != null) world.removeWorldAccess(updates);
        source.clear();
    }
}
