package dev.immersiveportals.classic.compat.roxy;

import java.lang.ref.SoftReference;
import java.lang.ref.WeakReference;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.Map;

import net.minecraft.block.Block;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.WorldClient;
import net.minecraft.client.settings.GameSettings;
import net.minecraft.world.biome.BiomeGenBase;

import dev.immersiveportals.classic.ImmersivePortals;
import dev.immersiveportals.classic.client.PortalHandoff;
import dev.immersiveportals.classic.config.PortalConfig;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;

public class RoxyModelCache {

    private static final boolean TRACE = Boolean.getBoolean("ipclassic.debugTransfer");
    private static final int DIMENSIONS = 4;
    private static final int MODELS = 1024;
    private static final int OBSERVATION_BYTES = 1 << 20;
    private static final Map<Profile, SoftReference<Table>> SAVED = new LinkedHashMap<>();
    private static WeakReference<WorldClient> world = new WeakReference<>(null);
    private static Table active;
    private static boolean restoring;
    private static BiomeGenBase[] registry;
    private static BiomeGenBase[] biomes;
    private static int reused;
    private static int extended;
    private static int restoredObservations;

    private RoxyModelCache() {}

    private record Profile(Path database, Class<?> provider, boolean fancy, boolean anaglyph, int ao, int mipmaps) {

        private boolean matches(GameSettings settings) {
            return fancy == settings.fancyGraphics && anaglyph == settings.anaglyph
                && ao == settings.ambientOcclusion
                && mipmaps == settings.mipmapLevels;
        }
    }

    private record Observation(int metadata, boolean standardShade, byte[] payload, Object model) {}

    private static class Table {

        private final Profile profile;
        private final Map<Block, Int2ObjectOpenHashMap<Object>> models = new IdentityHashMap<>();
        private final Map<String, Observation> observations = new HashMap<>();
        private int bytes;
        private int size;

        private Table(Profile profile) {
            this.profile = profile;
        }
    }

    /**
     * Each table retains the biome tints of one dimension on a verified connection.
     */
    public static void open(Minecraft client, Path database) {
        if (!PortalConfig.reuseTerrainAtlas || client.gameSettings == null) {
            clear();
            return;
        }
        var provider = client.theWorld.provider;
        var settings = client.gameSettings;
        boolean travel = PortalHandoff.changingDimension()
            && PortalHandoff.destinationPoint(provider.dimensionId) != null;
        for (var profile : SAVED.keySet()) {
            if (!profile.matches(settings) || profile.database()
                .equals(database) && profile.provider() != provider.getClass()) {
                clear();
                break;
            }
        }
        var key = new Profile(
            database,
            provider.getClass(),
            settings.fancyGraphics,
            settings.anaglyph,
            settings.ambientOcclusion,
            settings.mipmapLevels);
        var previous = SAVED.remove(key);
        /*
         * A normal dimension load rebuilds its own table while leaving the other dimensions available to a portal.
         */
        active = travel && previous != null ? previous.get() : null;
        restoring = active != null;
        registry = travel ? BiomeGenBase.getBiomeGenArray() : null;
        biomes = null;
        reused = extended = restoredObservations = 0;
        if (active == null) active = new Table(key);
        if (SAVED.size() >= DIMENSIONS) SAVED.remove(
            SAVED.keySet()
                .iterator()
                .next());
        SAVED.put(key, new SoftReference<>(active));
        world = new WeakReference<>(client.theWorld);
    }

    private static boolean current(int metadata) {
        return metadata >= 0 && metadata <= 0xFFFF && current();
    }

    private static boolean current() {
        if (active == null) return false;
        var client = Minecraft.getMinecraft();
        if (!client.func_152345_ab() || client.theWorld == null || world.get() != client.theWorld) return false;
        if (!PortalConfig.reuseTerrainAtlas || !PortalConfig.prepareDimensions
            || !active.profile.matches(client.gameSettings)) clear();
        else if (PortalConfig.seamlessTravel) return true;
        else detach();
        return false;
    }

    /*
     * The synchronous model restore iterates the same sparse registry for each tint, including duplicate entries.
     */
    public static BiomeGenBase[] tintBiomes(BiomeGenBase[] entries) {
        if (entries != registry || entries.length <= 256 || !current() || !PortalHandoff.changingDimension())
            return entries;
        if (biomes != null) return biomes;
        var compact = new BiomeGenBase[256];
        int size = 0;
        for (var biome : entries) {
            if (biome == null) continue;
            if (size == compact.length) compact = Arrays.copyOf(compact, size * 2);
            compact[size++] = biome;
        }
        biomes = size == compact.length ? compact : Arrays.copyOf(compact, size);
        return biomes;
    }

    public static Object restore(Block block, int metadata) {
        if (!restoring || !current(metadata) || !PortalHandoff.changingDimension()) return null;
        var variants = active.models.get(block);
        var model = variants == null ? null : variants.get(metadata);
        if (model != null) {
            reused++;
            if (metadata >= 16) extended++;
        }
        return model;
    }

    /**
     * Only the isolated renderer returns reusable models. Leave native fallback models untouched.
     */
    public static void remember(Block block, int metadata, Object model) {
        if (model == null || !current(metadata) || active.size >= MODELS) return;
        var variants = active.models.computeIfAbsent(block, ignored -> new Int2ObjectOpenHashMap<>(2));
        if (variants.put(metadata, model) == null) active.size++;
    }

    /*
     * The upstream store has already selected and verified the current record before this lookup.
     */
    public static Object restoreObservation(String name, int metadata, boolean standardShade, byte[] payload) {
        if (!restoring || !current(metadata) || !PortalHandoff.changingDimension()) return null;
        var saved = active.observations.get(name);
        if (saved == null || saved.metadata != metadata
            || saved.standardShade != standardShade
            || !Arrays.equals(saved.payload, payload)) return null;
        restoredObservations++;
        return saved.model;
    }

    public static void rememberObservation(String name, int metadata, boolean standardShade, byte[] payload,
        Object model) {
        if (model == null || payload == null || !current(metadata)) return;
        var previous = active.observations.remove(name);
        if (previous != null) active.bytes -= previous.payload.length;
        if (active.observations.size() >= MODELS || payload.length > OBSERVATION_BYTES - active.bytes) return;
        active.observations.put(name, new Observation(metadata, standardShade, payload.clone(), model));
        active.bytes += payload.length;
    }

    public static void started() {
        registry = biomes = null;
        if (TRACE && restoring) ImmersivePortals.LOG.info(
            "Roxy static model inputs {} reused={} retained={} extended={} observations={}/{}",
            active.profile.database()
                .getFileName(),
            reused,
            active.size,
            extended,
            restoredObservations,
            active.observations.size());
        restoring = false;
    }

    public static void detach() {
        registry = biomes = null;
        world.clear();
        active = null;
        restoring = false;
        reused = extended = restoredObservations = 0;
    }

    public static void clear() {
        detach();
        SAVED.clear();
    }
}
