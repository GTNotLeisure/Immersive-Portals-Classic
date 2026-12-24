package dev.immersiveportals.classic.client.render;

import java.lang.ref.WeakReference;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import net.minecraft.client.Minecraft;
import net.minecraft.entity.EntityLivingBase;

import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL33;
import org.lwjgl.opengl.GLContext;

import dev.immersiveportals.classic.ImmersivePortals;
import dev.immersiveportals.classic.client.ClientPortals;
import dev.immersiveportals.classic.compat.Mods;
import dev.immersiveportals.classic.compat.SGCraftPortals;
import dev.immersiveportals.classic.core.geom.FramelessShape;
import dev.immersiveportals.classic.core.math.Vec3D;
import dev.immersiveportals.classic.core.portal.PortalFlags;
import dev.immersiveportals.classic.core.portal.PortalSnapshot;

public class PortalOcclusion implements AutoCloseable {

    private final Map<UUID, Probe> probes = new HashMap<>();
    private boolean checked;
    private boolean disabled;
    private long frame;
    private long firstFrame;
    private int perspective;
    private WeakReference<EntityLivingBase> observer = new WeakReference<>(null);

    private static boolean supported() {
        return PortalCompatibility.supportsOcclusionQueries() && GLContext.getCapabilities().OpenGL33;
    }

    private static boolean available() {
        return GL15.glGetQueryi(GL33.GL_ANY_SAMPLES_PASSED, GL15.GL_CURRENT_QUERY) == 0;
    }

    private static int result(int query) {
        return GL15.glGetQueryObjecti(query, GL15.GL_QUERY_RESULT_AVAILABLE) == 0 ? -1
            : GL15.glGetQueryObjecti(query, GL15.GL_QUERY_RESULT);
    }

    /*
     * An invisible fallback can be hidden by an actor, a nearby wall or a different native LOD. Retest it soon.
     */
    public static class Landing implements AutoCloseable {

        private static final int LIMIT = 8;
        private final Map<PortalSectionMesh, Tile> tiles = new IdentityHashMap<>();
        private final Query[] queries = new Query[LIMIT];
        private Vec3D focus;
        private PortalCamera camera;
        private int frame;
        private int count;
        private int cursor;
        private boolean eligible;
        private boolean disabled;

        private static class Tile {

            private int seen;
            private int consecutive;
            private int retry;
            private int hiddenUntil;
            private boolean pending;
            private PortalCamera hiddenFrom;

            private boolean eligible(int frame) {
                return consecutive >= 3 && !pending && frame >= retry;
            }
        }

        private static class Query {

            private final int id = GL15.glGenQueries();
            private PortalCamera camera;
            private Tile tile;
            private int issued;
        }

        protected void nextFrame(Vec3D focus, PortalCamera camera) {
            if (disabled) return;
            if (this.focus != focus) {
                close();
                this.focus = focus;
            }
            this.camera = camera;
            cursor = 0;
            eligible = false;
            frame++;
            tiles.values()
                .removeIf(tile -> tile.seen != frame - 1);
            try {
                for (int i = 0; i < count; i++) {
                    var query = queries[i];
                    var tile = query.tile;
                    if (tile == null) continue;
                    int result = result(query.id);
                    if (result < 0) continue;
                    tile.pending = false;
                    if (result == 0 && frame - query.issued <= 3 && camera.sameOcclusionView(query.camera)) {
                        tile.hiddenFrom = query.camera;
                        tile.hiddenUntil = frame + 3;
                    } else tile.retry = frame + LIMIT;
                    query.tile = null;
                    query.camera = null;
                }
            } catch (RuntimeException | LinkageError failure) {
                disable(failure);
            }
        }

        protected boolean visible(PortalSectionMesh mesh, boolean uploaded) {
            if (disabled || mesh.hasTranslucent()) return true;
            if (!uploaded) {
                tiles.remove(mesh);
                return true;
            }
            var tile = tiles.computeIfAbsent(mesh, ignored -> new Tile());
            tile.seen = frame;
            tile.consecutive++;
            if (tile.hiddenFrom != null) {
                if (frame < tile.hiddenUntil && camera.sameOcclusionView(tile.hiddenFrom)) return false;
                tile.hiddenFrom = null;
            }
            if (tile.eligible(frame)) eligible = true;
            return true;
        }

        /*
         * Query the existing draw only. Never wait for a result or interrupt another renderer's query.
         */
        protected void drawOpaque(List<PortalSectionMesh> meshes, Vec3D eye) {
            if (!eligible || !canQuery()) {
                PortalSectionMesh.drawOpaque(meshes, eye, null);
                return;
            }
            for (var mesh : meshes) {
                var tile = cursor < LIMIT ? tiles.get(mesh) : null;
                boolean query = tile != null && tile.eligible(frame) && begin(tile);
                try {
                    mesh.draw(eye, 0, null);
                } finally {
                    if (query) {
                        try {
                            GL15.glEndQuery(GL33.GL_ANY_SAMPLES_PASSED);
                        } catch (RuntimeException | LinkageError failure) {
                            disable(failure);
                        }
                    }
                }
            }
        }

        private boolean canQuery() {
            try {
                if (count == 0 && !supported()) disabled = true;
                return !disabled && available();
            } catch (RuntimeException | LinkageError failure) {
                disable(failure);
                return false;
            }
        }

        private boolean begin(Tile tile) {
            try {
                while (cursor < count && queries[cursor].tile != null) cursor++;
                if (cursor >= LIMIT) return false;
                if (cursor == count) {
                    var query = new Query();
                    if (query.id == 0) {
                        disabled = true;
                        cursor = LIMIT;
                        return false;
                    }
                    queries[count++] = query;
                }
                var query = queries[cursor++];
                GL15.glBeginQuery(GL33.GL_ANY_SAMPLES_PASSED, query.id);
                query.camera = camera;
                query.issued = frame;
                query.tile = tile;
                tile.pending = true;
                return true;
            } catch (RuntimeException | LinkageError failure) {
                disable(failure);
                return false;
            }
        }

        private void disable(Throwable failure) {
            cursor = LIMIT;
            disabled = true;
            ImmersivePortals.LOG.warn("Disabling distant terrain occlusion queries on this renderer", failure);
        }

        @Override
        public void close() {
            if (focus == null && count == 0) return;
            while (count > 0) {
                var query = queries[--count];
                queries[count] = null;
                GL15.glDeleteQueries(query.id);
            }
            tiles.clear();
            focus = null;
            camera = null;
            eligible = false;
            frame = 0;
        }
    }

    private static class Probe {

        private final int query = GL15.glGenQueries();
        private PortalSnapshot portal;
        private PortalCamera camera;
        private float left, right, bottom, top;
        private long issued;

        private boolean covers(PortalSurface surface) {
            // A zoom change or opening iris can reveal geometry with a stationary camera.
            return left <= surface.left() && right >= surface.right()
                && bottom <= surface.bottom()
                && top >= surface.top();
        }

        private void delete() {
            if (query != 0) {
                GL15.glDeleteQueries(query);
            }
        }
    }

    public void nextFrame() {
        frame++;
        var client = Minecraft.getMinecraft();
        if (observer.get() != client.renderViewEntity || perspective != client.gameSettings.thirdPersonView) {
            observer = new WeakReference<>(client.renderViewEntity);
            perspective = client.gameSettings.thirdPersonView;
            firstFrame = frame;
        }
        if ((frame & 63) == 0) {
            probes.values()
                .removeIf(probe -> {
                    if (frame - probe.issued < 180) {
                        return false;
                    }
                    probe.delete();
                    return true;
                });
        }
    }

    public boolean visible(PortalCamera camera, PortalSnapshot portal, PortalSurface surface) {
        if (disabled || !portal.hasFlag(PortalFlags.OCCLUSION_CULLABLE) || portal.distanceTo(camera.eye()) < 2) {
            return true;
        }
        // A live opening can reveal a different interior without expanding its projected rectangle.
        if (dynamic(portal)) {
            var old = probes.get(portal.id());
            if (old != null) old.portal = null;
            return true;
        }
        try {
            if (!checked) {
                checked = true;
                if (!supported()) {
                    disabled = true;
                    return true;
                }
            }
            // The samples-passed targets share a single query binding. Never end another renderer's query.
            if (!available()) return true;
            Probe probe = probes.computeIfAbsent(portal.id(), id -> new Probe());
            if (probe.query == 0) {
                disabled = true;
                return true;
            }
            boolean visible = true;
            if (probe.issued != 0) {
                int result = result(probe.query);
                if (result < 0) return true;
                if (probe.issued >= firstFrame && frame - probe.issued <= 3
                    && probe.portal == portal
                    && probe.covers(surface)
                    && camera.sameOcclusionView(probe.camera)) {
                    visible = result != 0;
                }
            }
            GL15.glBeginQuery(GL33.GL_ANY_SAMPLES_PASSED, probe.query);
            try {
                surface.drawDepthProbe();
            } finally {
                GL15.glEndQuery(GL33.GL_ANY_SAMPLES_PASSED);
            }
            probe.portal = portal;
            probe.camera = camera;
            probe.left = surface.left();
            probe.right = surface.right();
            probe.bottom = surface.bottom();
            probe.top = surface.top();
            probe.issued = frame;
            return visible;
        } catch (RuntimeException | LinkageError failure) {
            disabled = true;
            ImmersivePortals.LOG.warn("Disabling portal occlusion queries on this renderer", failure);
            return true;
        }
    }

    private static boolean dynamic(PortalSnapshot portal) {
        if (portal.shape() instanceof FramelessShape || portal.hasFlag(PortalFlags.CLOSING)
            || ClientPortals.spawnReveal(portal.id()) < 1) return true;
        var face = ClientPortals.attached(portal.id());
        return face != null && (Mods.Id.GTNL.equals(
            face.group()
                .attachment()
                .provider())
            || SGCraftPortals.portalReveal(portal) < 1);
    }

    @Override
    public void close() {
        probes.values()
            .forEach(Probe::delete);
        probes.clear();
        observer.clear();
    }
}
