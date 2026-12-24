package dev.immersiveportals.classic.compat.roxy;

import java.lang.invoke.MethodHandle;
import java.lang.ref.WeakReference;
import java.nio.ByteBuffer;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.WorldClient;

import dev.immersiveportals.classic.ImmersivePortals;
import dev.immersiveportals.classic.client.PortalHandoff;
import dev.immersiveportals.classic.config.PortalConfig;
import dev.immersiveportals.classic.core.math.Vec3D;
import it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap;
import it.unimi.dsi.fastutil.ints.Int2LongOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2LongOpenHashMap;

public class RoxyHierarchy {

    private static final long REQUEST_NANOS = 2_000_000_000L;
    private static final long HANDOFF_NANOS = 12_000_000_000L;
    private static final int EMPTY_GEOMETRY = 0xFFFFFE;
    private static volatile RoxyHierarchy active;
    private static int depthTexture;
    private static boolean renderedThisFrame;

    private final WeakReference<Object> owner;
    private final WeakReference<WorldClient> world;
    private final int dimension;
    private final Vec3D landing;
    private final long started = System.nanoTime();
    private final boolean debug = Boolean.getBoolean("ipclassic.debugTransfer");

    /*
     * Only the destination's node worker consumes this budget.
     */
    private int children = 192;
    private volatile int requests;

    /*
     * Only the render thread reads the native upload batch or queries readiness.
     */
    private WeakReference<Object> tracker;
    private final Int2LongOpenHashMap positions = new Int2LongOpenHashMap();
    private final Long2LongOpenHashMap available = new Long2LongOpenHashMap();
    private final int[] writes = new int[5];
    private int frames;

    private RoxyHierarchy(Object manager, WorldClient world, Vec3D landing) {
        this.owner = new WeakReference<>(manager);
        this.world = new WeakReference<>(world);
        this.dimension = world.provider.dimensionId;
        this.landing = landing;
        positions.defaultReturnValue(-1L);
        available.defaultReturnValue(-1L);
    }

    /*
     * The destination can present a main frame before Roxy has a viewport or while environmental fog hides it.
     */
    public static void beginFrame() {
        depthTexture = 0;
        renderedThisFrame = false;
    }

    public static void depthTexture(int id) {
        depthTexture = id;
    }

    public static int depthTexture() {
        return depthTexture;
    }

    public static void begin(Object manager) {
        active = null;
        if (!PortalConfig.prepareDimensions || !PortalConfig.seamlessTravel || !RoxyResourceHandoff.reusing()) return;
        var world = Minecraft.getMinecraft().theWorld;
        var point = PortalHandoff.destinationPoint(world.provider.dimensionId);
        if (point != null) active = new RoxyHierarchy(manager, world, point);
    }

    public static void stop(Object manager) {
        var plan = active;
        if (plan != null && plan.owner.get() == manager) active = null;
    }

    public static void prime(Object tracker, MethodHandle center) throws Throwable {
        var plan = active;
        if (plan == null || plan.tracker != null || !plan.current()) return;
        var manager = plan.owner.get();
        if (manager == null || manager.getClass()
            .getClassLoader()
            != tracker.getClass()
                .getClassLoader())
            return;
        plan.tracker = new WeakReference<>(tracker);
        center.invoke(tracker, plan.landing.x(), plan.landing.z());
    }

    /**
     * Request leaves on the native worker after it publishes the complete sibling group.
     */
    public static void completed(Object manager, long position, byte mask, Object batch, MethodHandle childMask,
        MethodHandle issue, MethodHandle childPosition) throws Throwable {
        var plan = active;
        if (plan == null || mask == 0
            || plan.owner.get() != manager
            || plan.requests >= 48
            || plan.children == 0
            || System.nanoTime() - plan.started >= REQUEST_NANOS) return;
        if (batch == null) {
            plan.refine(manager, issue, position, mask);
            return;
        }
        if (position >>> 60 <= 2) return;
        for (int bits = Byte.toUnsignedInt(mask); bits != 0; bits &= bits - 1) {
            int index = Integer.numberOfTrailingZeros(bits);
            byte descendants = (byte) childMask.invoke(batch, index);
            if (descendants != 0) {
                plan.refine(manager, issue, (long) childPosition.invokeExact(position, index), descendants);
            }
        }
    }

    private void refine(Object manager, MethodHandle issue, long position, byte mask) throws Throwable {
        int cost = Integer.bitCount(Byte.toUnsignedInt(mask));
        if (cost > children || requests >= 48) return;
        int level = (int) (position >>> 60);
        int radius = switch (level) {
            case 4 -> 600;
            case 3 -> 384;
            case 2 -> 224;
            default -> 0;
        };
        if (radius == 0) return;
        int size = 32 << level;
        int x = (int) (position << 36 >> 40) * size;
        int z = (int) (position << 12 >> 40) * size;
        double dx = Math.max(0, Math.max(x - landing.x(), landing.x() - x - size));
        double dz = Math.max(0, Math.max(z - landing.z(), landing.z() - z - size));
        if (dx * dx + dz * dz > radius * radius) return;
        children -= cost;
        requests++;
        issue.invoke(manager, position);
    }

    /**
     * A negative scatter destination selects geometry metadata. Do not retain native addresses.
     */
    public static void uploaded(Object manager, Int2IntOpenHashMap locations, Object buffer, MethodHandle view)
        throws Throwable {
        var plan = active;
        if (plan == null || plan.owner.get() != manager || !plan.current() || locations.isEmpty()) return;
        var data = (ByteBuffer) view.invoke(buffer);
        var entries = locations.int2IntEntrySet()
            .fastIterator();
        while (entries.hasNext()) {
            var entry = entries.next();
            int id = entry.getIntKey();
            if (id < 0) continue;
            int offset = entry.getIntValue() << 4;
            long position = (long) data.getInt(offset) << 32 | Integer.toUnsignedLong(data.getInt(offset + 4));
            int geometry = data.getInt(offset + 8) & 0xFFFFFF;
            plan.update(id, position, geometry);
        }
    }

    private void update(int id, long position, int geometry) {
        int level = (int) (position >>> 60);
        boolean valid = level >= 2 && level <= 4 && geometry < EMPTY_GEOMETRY;
        long previous = positions.get(id);
        if (previous != -1L && (!valid || previous != position)) {
            positions.remove(id);
            if ((int) available.get(previous) == id) available.remove(previous);
        }
        if (!valid) return;
        writes[level]++;
        if (previous == position && (int) available.get(position) == id) return;
        positions.put(id, position);
        /*
         * Keep the portal mesh through the upload frame and one subsequent opaque pass.
         */
        available.put(position, (long) (frames + 2) << 32 | Integer.toUnsignedLong(id));
    }

    public static void rendered(Object tracker) {
        var plan = active;
        if (plan == null || plan.tracker == null || plan.tracker.get() != tracker || !plan.current()) return;
        renderedThisFrame = true;
        int frame = ++plan.frames;
        if (plan.debug && frame <= 128 && (frame & frame - 1) == 0) {
            ImmersivePortals.LOG.info(
                "Roxy hierarchy dimension={} frame={} requests={} writes2={} writes3={} writes4={} regions={}",
                plan.dimension,
                frame,
                plan.requests,
                plan.writes[2],
                plan.writes[3],
                plan.writes[4],
                plan.available.size());
        }
    }

    /*
     * A native upload only qualifies this exact level for occlusion testing. Traversal can still select other nodes.
     */
    public static boolean ready(int dimension, int level, int x, int y, int z) {
        var plan = active;
        if (!renderedThisFrame || plan == null
            || plan.dimension != dimension
            || level < 2
            || level > 4
            || !plan.current()) return false;
        long key = (long) level << 60 | (long) (y & 255) << 52
            | (long) (z & 0xFFFFFF) << 28
            | (long) (x & 0xFFFFFF) << 4;
        return plan.available.get(key) >>> 32 <= plan.frames;
    }

    private boolean current() {
        var clientWorld = world.get();
        if (clientWorld != null && clientWorld == Minecraft.getMinecraft().theWorld
            && PortalConfig.prepareDimensions
            && PortalConfig.seamlessTravel
            && System.nanoTime() - started < HANDOFF_NANOS
            && PortalHandoff.terrainPending()) return true;
        active = null;
        return false;
    }
}
