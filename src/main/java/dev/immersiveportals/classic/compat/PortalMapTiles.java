package dev.immersiveportals.classic.compat;

import java.io.File;
import java.lang.ref.WeakReference;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.IReloadableResourceManager;
import net.minecraft.client.resources.IResourceManager;

import cpw.mods.fml.common.Optional;
import dev.immersiveportals.classic.ImmersivePortals;
import dev.immersiveportals.classic.client.ClientPortals;
import dev.immersiveportals.classic.client.PortalHandoff;
import dev.immersiveportals.classic.client.RemoteBlocks;
import dev.immersiveportals.classic.config.PortalConfig;
import dev.immersiveportals.classic.core.math.Vec3D;
import journeymap.client.JourneymapClient;
import journeymap.client.feature.Feature;
import journeymap.client.feature.FeatureManager;
import journeymap.client.io.FileHandler;
import journeymap.client.model.MapType;
import journeymap.client.model.RegionCoord;
import journeymap.client.render.texture.TextureImpl;
import journeymap.client.ui.UIManager;
import journeymap.client.ui.minimap.MiniMap;

public class PortalMapTiles {

    public static final int GRID_CAPACITY = 9;
    private static final long KEEP_NANOS = 30_000_000_000L;
    private static final long PREPARE_NANOS = 3_000_000_000L;
    private static final long UPLOAD_INTERVAL = 10_000_000L;
    private static final Map<Key, Tile> WAITING = new HashMap<>();
    private static final Map<Key, Tile> EARLIER = new HashMap<>();
    private static final Map<Key, Tile> DEPARTING = new HashMap<>();
    private static final Map<Key, PortalMapRegion> PREPARING = new LinkedHashMap<>();
    private static Grid grid;
    private static File settingsDirectory;
    private static long prepareUntil;
    private static long nextUpload;
    private static WeakReference<IResourceManager> resources = new WeakReference<>(null);
    private static WeakReference<IResourceManager> unavailable = new WeakReference<>(null);
    private static WeakReference<Object> connection = new WeakReference<>(null);
    private static String worldId;
    private static long deadline;
    private static long earlierDeadline;
    private static int destination;
    private static Thread owner;

    private PortalMapTiles() {}

    public interface RegionHolder {

        boolean ipclassic$displays(MapType layer);
    }

    private record Key(Path path, MapType type) {}

    private record Grid(File directory, int dimension, MapType.Name layer, int slice, int x, int z, int dx, int dz,
        boolean full) {}

    public record Tile(TextureImpl texture, PortalMapImages.Region saved) {

        public boolean blank() {
            return saved == null;
        }

        private boolean unchanged(Path path) {
            if (!texture.hasImage() || !texture.isBound() && !texture.isBindNeeded()) return false;
            if (!blank()) return saved.unchanged(texture.getImage(), path);
            return missing(path);
        }
    }

    /*
     * JourneyMap reads only readable files. Leave existing but unreadable files to the native holder.
     */
    private static boolean missing(Path path) {
        try {
            var file = path.toFile();
            return !file.canRead() && !file.exists();
        } catch (SecurityException | UnsupportedOperationException unavailable) {
            return false;
        }
    }

    @Optional.Method(modid = Mods.Id.JOURNEY_MAP)
    public static void prepare(Minecraft client, JourneymapClient map, int dimension, Vec3D exit) {
        if (owner != null || !(client.getResourceManager() instanceof IReloadableResourceManager manager)
            || !observe(manager)) return;
        expire(client);
        var directory = MiniMap.state()
            .getWorldDir();
        String id = map.getCurrentWorldId();
        if (directory == null || !directory.equals(FileHandler.getJMWorldDirForWorldId(client, id))) return;
        var properties = UIManager.getInstance()
            .getMiniMap()
            .getCurrentMinimapProperties();
        if (properties == null) return;
        PortalMapSettings.prepareModNames();
        if (!directory.equals(settingsDirectory) || connection.get() != client.getNetHandler()
            || !Objects.equals(worldId, id)) {
            PortalMapEncoding.clear();
            settingsDirectory = directory;
        }
        PortalMapEncoding.prepare(client.thePlayer.ticksExisted);
        int x = (int) Math.floor(exit.x()), z = (int) Math.floor(exit.z());
        int feet = (int) Math.floor(exit.y() - client.thePlayer.getEyeHeight());
        boolean cave = !ClientPortals.terrain()
            .hasSky(dimension)
            || properties.showCaves.get() && FeatureManager.isAllowed(Feature.MapCaves)
                && covered(dimension, x, feet, z);
        var layer = cave ? MapType.Name.underground
            : properties.getPreferredMapType()
                .get();
        if (layer == null) return;
        int slice = layer == MapType.Name.underground ? Math.max(0, Math.min(15, (int) Math.floor(exit.y() / 16))) : 0;
        int rx = RegionCoord.getRegionPos(x >> 4), rz = RegionCoord.getRegionPos(z >> 4);
        int dx = (x & 511) < 256 ? -1 : 1, dz = (z & 511) < 256 ? -1 : 1;
        boolean full = properties.zoomLevel.get() == 0;
        var next = new Grid(directory, dimension, layer, slice, rx, rz, dx, dz, full);
        prepareUntil = System.nanoTime() + PREPARE_NANOS;
        /*
         * Repeated approaches reuse the grid. Adoption still checks each file.
         */
        if (next.equals(grid)) return;
        var type = new MapType(layer, slice, dimension);
        var folder = RegionCoord.getDimPath(directory, dimension)
            .resolve(type.isUnderground() ? Integer.toString(type.vSlice) : type.name());
        var keys = new LinkedHashSet<Key>(GRID_CAPACITY);
        keys.add(key(folder, type, rx, rz));
        keys.add(key(folder, type, rx + dx, rz));
        keys.add(key(folder, type, rx, rz + dz));
        keys.add(key(folder, type, rx + dx, rz + dz));
        /**
         * At native zoom every tile spans a region. Even the smallest grid loads a full 3 by 3.
         */
        if (full) {
            keys.add(key(folder, type, rx - dx, rz));
            keys.add(key(folder, type, rx, rz - dz));
            keys.add(key(folder, type, rx - dx, rz + dz));
            keys.add(key(folder, type, rx + dx, rz - dz));
            keys.add(key(folder, type, rx - dx, rz - dz));
        }
        for (var iterator = PREPARING.entrySet()
            .iterator(); iterator.hasNext();) {
            var entry = iterator.next();
            if (keys.contains(entry.getKey())) continue;
            entry.getValue()
                .close();
            iterator.remove();
        }
        connection = new WeakReference<>(client.getNetHandler());
        worldId = id;
        reserveGrid(keys);
        for (var key : keys) {
            if (WAITING.containsKey(key) || EARLIER.containsKey(key) || PREPARING.containsKey(key)) continue;
            PREPARING.put(key, PortalMapRegion.prepare(key.path()));
        }
        grid = next;
    }

    /*
     * The earlier grid borrows only unused preparation slots. Always give the requested exit priority.
     */
    private static void reserveGrid(Set<Key> keys) {
        if (EARLIER.isEmpty()) return;
        int spare = GRID_CAPACITY;
        for (var key : keys) if (!WAITING.containsKey(key)) spare--;
        for (var iterator = EARLIER.entrySet()
            .iterator(); iterator.hasNext();) {
            var item = iterator.next();
            if (keys.contains(item.getKey()) || spare-- > 0) continue;
            item.getValue()
                .texture()
                .queueForDeletion();
            iterator.remove();
        }
    }

    /*
     * Predict the cave layer from streamed columns only. JourneyMap chooses the actual layer on arrival.
     */
    private static boolean covered(int dimension, int x, int feet, int z) {
        if (feet < 0) return true;
        if (feet >= 254 || !(ClientPortals.terrain()
            .blocks(dimension) instanceof RemoteBlocks world)) return false;
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                if (!world.hasColumn((x + dx) >> 4, (z + dz) >> 4) || world.getHeightValue(x + dx, z + dz) <= feet + 2)
                    return false;
            }
        }
        return true;
    }

    private static Key key(Path folder, MapType type, int x, int z) {
        return new Key(folder.resolve(x + "," + z + ".png"), type);
    }

    public static boolean begin() {
        if (!PortalMapView.resuming() || owner != null) return false;
        var client = Minecraft.getMinecraft();
        if (!client.func_152345_ab() || client.getNetHandler() == null
            || client.theWorld == null
            || client.thePlayer == null
            || client.thePlayer.worldObj != client.theWorld
            || PortalHandoff.destinationPoint(client.theWorld.provider.dimensionId) == null
            || !(client.getResourceManager() instanceof IReloadableResourceManager manager)) return false;
        if (!observe(manager)) return false;
        PortalMapImages.beforeFlush();
        expire(client);
        if (grid == null || grid.dimension != client.theWorld.provider.dimensionId
            || prepareUntil - System.nanoTime() <= 0
            || connection.get() != client.getNetHandler()
            || !Objects.equals(
                worldId,
                JourneymapClient.getInstance()
                    .getCurrentWorldId()))
            PortalMapEncoding.clear();
        connection = new WeakReference<>(client.getNetHandler());
        worldId = JourneymapClient.getInstance()
            .getCurrentWorldId();
        destination = client.theWorld.provider.dimensionId;
        owner = Thread.currentThread();
        return true;
    }

    private static boolean observe(IReloadableResourceManager manager) {
        var old = resources.get();
        if (old == manager) return true;
        if (unavailable.get() == manager) return false;
        if (old != null || !WAITING.isEmpty() || !EARLIER.isEmpty() || !PREPARING.isEmpty()) {
            clear();
            PortalMapImages.invalidate();
        }
        try {
            manager.registerReloadListener(PortalMapTiles::reload);
            resources = new WeakReference<>(manager);
            unavailable.clear();
            return true;
        } catch (RuntimeException | LinkageError failure) {
            resources.clear();
            unavailable = new WeakReference<>(manager);
            ImmersivePortals.LOG
                .warn("JourneyMap will load fresh tiles because reload tracking is unavailable", failure);
            return false;
        }
    }

    private static void reload(IResourceManager manager) {
        /**
         * Registering a new listener can invoke it immediately.
         */
        if (resources.get() != manager) return;
        clear();
        PortalMapImages.invalidate();
    }

    public static boolean active() {
        return owner == Thread.currentThread();
    }

    /**
     * Called with the holder's write lock after the old cache has flushed. The caller still clears
     * its texture field. A dirty, incomplete or unbound texture follows the original deletion path.
     */
    public static boolean retain(Path path, MapType type, TextureImpl texture, boolean blank) {
        if (!active() || type.dimension == destination
            || DEPARTING.size() >= GRID_CAPACITY
            || texture == null
            || !texture.isBound()
            || !texture.hasImage()) return false;
        var image = texture.getImage();
        if (image.getWidth() != 512 || image.getHeight() != 512) return false;
        var saved = blank ? null : PortalMapImages.saved(image);
        if (!blank && saved == null) return false;
        return DEPARTING.putIfAbsent(new Key(path, type), new Tile(texture, saved)) == null;
    }

    public static Tile take(Path path, MapType type) {
        if (!active() || type.dimension != destination) return null;
        var key = new Key(path, type);
        var tile = WAITING.remove(key);
        if (tile == null) tile = EARLIER.remove(key);
        if (tile == null) {
            var region = PREPARING.remove(key);
            if (region != null) tile = region.take();
        }
        if (tile != null) {
            if (tile.unchanged(path)) return tile;
            if (tile.texture()
                .isBound())
                tile.texture()
                    .queueForDeletion();
        }
        /**
         * A cave layer change can reuse only a blank texture that no holder has used.
         */
        if (PREPARING.isEmpty() || !missing(path)) return null;
        for (var iterator = PREPARING.values()
            .iterator(); iterator.hasNext();) {
            var blank = iterator.next()
                .takeBlank();
            if (blank == null) continue;
            iterator.remove();
            blank.texture()
                .setDescription(path.toString());
            return blank;
        }
        return null;
    }

    public static void finish(boolean success) {
        if (!active()) return;
        owner = null;
        PortalMapSettings.finish();
        if (!success) {
            clear();
            return;
        }
        PortalMapEncoding.revisit();
        releaseGrid();
        rotate(System.nanoTime());
        PortalHandoff.refreshHud();
    }

    /*
     * A rapid return may reuse the earlier grid only within three seconds of its original departure.
     */
    private static void rotate(long now) {
        release(EARLIER);
        earlierDeadline = deadline - KEEP_NANOS + PREPARE_NANOS;
        boolean rapid = earlierDeadline - now > 0;
        WAITING.forEach((key, tile) -> {
            if (rapid && key.type.dimension != destination && !DEPARTING.containsKey(key)) EARLIER.put(key, tile);
            else tile.texture()
                .queueForDeletion();
        });
        WAITING.clear();
        WAITING.putAll(DEPARTING);
        DEPARTING.clear();
        deadline = now + KEEP_NANOS;
    }

    public static void tick() {
        var client = Minecraft.getMinecraft();
        if (!client.func_152345_ab()) return;
        if (PortalConfig.prepareDimensions && PortalConfig.seamlessTravel
            && client.theWorld != null
            && client.getResourceManager() instanceof IReloadableResourceManager manager) observe(manager);
        expire(client);
    }

    /*
     * A second portal may be only a few ticks away while the previous landing is still visible.
     */
    public static void upload() {
        if (PREPARING.isEmpty() || owner != null) return;
        var client = Minecraft.getMinecraft();
        if (!client.func_152345_ab() || client.thePlayer == null
            || nextUpload != 0 && nextUpload - System.nanoTime() > 0) return;
        try {
            expire(client);
            if (grid == null || client.thePlayer.worldObj != client.theWorld
                || grid.dimension == client.theWorld.provider.dimensionId
                || PortalHandoff.pendingFace() != null
                || PortalHandoff.firstDimensionFrame(client.theWorld)) return;
            for (var region : PREPARING.values()) {
                if (!region.upload()) continue;
                nextUpload = System.nanoTime() + UPLOAD_INTERVAL;
                break;
            }
        } catch (RuntimeException | LinkageError failure) {
            dropPrepared();
            ImmersivePortals.LOG.debug("JourneyMap will upload regions on arrival", failure);
        }
    }

    private static void dropPrepared() {
        PortalMapEncoding.clear();
        settingsDirectory = null;
        releaseGrid();
    }

    private static void releaseGrid() {
        grid = null;
        for (var region : PREPARING.values()) region.close();
        PREPARING.clear();
        nextUpload = 0;
        prepareUntil = 0;
    }

    private static void expire(Minecraft client) {
        if (owner != null || WAITING.isEmpty() && EARLIER.isEmpty() && PREPARING.isEmpty()) return;
        long now = System.nanoTime();
        if (!EARLIER.isEmpty() && earlierDeadline - now <= 0) {
            grid = null;
            release(EARLIER);
        }
        if (!WAITING.isEmpty() && deadline - now <= 0) {
            grid = null;
            release(WAITING);
        }
        if (!PREPARING.isEmpty() && prepareUntil - now <= 0) dropPrepared();
        if (!PortalConfig.prepareDimensions || !PortalConfig.seamlessTravel
            || client.theWorld == null
            || client.getNetHandler() == null
            || connection.get() != client.getNetHandler()
            || client.getResourceManager() != resources.get()
            || !Objects.equals(
                worldId,
                JourneymapClient.getInstance()
                    .getCurrentWorldId()))
            clear();
    }

    public static void clear() {
        owner = null;
        PortalMapSettings.clear();
        dropPrepared();
        release(WAITING);
        release(EARLIER);
        release(DEPARTING);
        connection.clear();
        worldId = null;
        deadline = 0;
        earlierDeadline = 0;
    }

    private static void release(Map<Key, Tile> tiles) {
        for (var tile : tiles.values()) tile.texture()
            .queueForDeletion();
        tiles.clear();
    }
}
