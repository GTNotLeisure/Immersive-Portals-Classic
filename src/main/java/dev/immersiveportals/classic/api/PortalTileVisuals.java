package dev.immersiveportals.classic.api;

import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import net.minecraft.block.Block;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.network.play.server.S24PacketBlockAction;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.world.World;

import dev.immersiveportals.classic.ImmersivePortals;

public class PortalTileVisuals {

    private static final Map<Class<?>, Binding<?>> BY_TYPE = new ConcurrentHashMap<>();
    private static final Map<String, Binding<?>> BY_ID = new ConcurrentHashMap<>();
    private static final Set<Class<?>> EVENT_WARNINGS = ConcurrentHashMap.newKeySet();
    private static volatile ClassValue<Binding<?>> bindings = lookup();

    private PortalTileVisuals() {}

    public interface Adapter<T extends TileEntity> {

        /** Return only public visual fields, or null to use the standard description. */
        NBTTagCompound describe(T server);

        /** Called on a read-only world. Custom creators must reject unrelated blocks. */
        default TileEntity create(World view, Block block, int metadata, NBTTagCompound data) {
            return block.createTileEntity(view, metadata);
        }

        /** The detached tile has coordinates and can already resolve itself through the scene. */
        void apply(T display, NBTTagCompound data);

        /** Existing displays can retain animation state when the description changes in place. */
        default boolean reusable() {
            return false;
        }

        /** Return true to request another client animation tick. Never run machine logic here. */
        default boolean animate(T display) {
            return false;
        }

        /**
         * Supply a public block action only for tiles without native descriptions.
         */
        default S24PacketBlockAction initialBlockEvent(T server) {
            return null;
        }

        /**
         * Seed live interpolation after a recognized action. A prior preview is optional.
         */
        default boolean initializeAnimation(T live, T preview, int event, int value) {
            return false;
        }
    }

    public record Visual(String provider, NBTTagCompound data) {}

    private record Binding<T extends TileEntity> (String id, Class<T> type, Adapter<T> adapter, boolean family) {

        private Visual describe(TileEntity tile) {
            var data = adapter.describe(type.cast(tile));
            return data == null ? null : new Visual(id, data);
        }

        private void apply(TileEntity display, NBTTagCompound data) {
            adapter.apply(type.cast(display), data);
        }

        private boolean animate(TileEntity display) {
            return adapter.animate(type.cast(display));
        }

        private S24PacketBlockAction initialBlockEvent(TileEntity server) {
            return adapter.initialBlockEvent(type.cast(server));
        }

        private boolean initializeAnimation(TileEntity live, TileEntity preview, int event, int value) {
            return adapter.initializeAnimation(type.cast(live), type.cast(preview), event, value);
        }
    }

    private static ClassValue<Binding<?>> lookup() {
        return new ClassValue<>() {

            @Override
            protected Binding<?> computeValue(Class<?> type) {
                for (Class<?> base = type; base != null && base != Object.class; base = base.getSuperclass()) {
                    var binding = BY_TYPE.get(base);
                    if (binding != null && (base == type || binding.family())) return binding;
                }
                return null;
            }
        };
    }

    public static <T extends TileEntity> void register(String provider, Class<T> type, Adapter<T> adapter) {
        register(provider, type, adapter, false);
    }

    public static <T extends TileEntity> void registerFamily(String provider, Class<T> base, Adapter<T> adapter) {
        register(provider, base, adapter, true);
    }

    private static synchronized <T extends TileEntity> void register(String provider, Class<T> type, Adapter<T> adapter,
        boolean family) {
        Objects.requireNonNull(type);
        Objects.requireNonNull(adapter);
        if (provider.length() > 96 || !provider.matches("[a-z0-9_.-]+:[a-z0-9_./-]+"))
            throw new IllegalArgumentException("Expected a namespaced tile visual ID");
        if (BY_TYPE.containsKey(type) || BY_ID.containsKey(provider))
            throw new IllegalArgumentException("Duplicate tile visual registration " + provider);
        var binding = new Binding<>(provider, type, adapter, family);
        BY_ID.put(provider, binding);
        BY_TYPE.put(type, binding);
        bindings = lookup();
    }

    public static Visual describe(TileEntity server) {
        var binding = bindings.get(server.getClass());
        return binding == null ? null : binding.describe(server);
    }

    public static TileEntity create(Visual visual, World view, Block block, int metadata) {
        var binding = BY_ID.get(visual.provider());
        if (binding == null || !view.isRemote) return null;
        var tile = binding.adapter()
            .create(view, block, metadata, visual.data());
        return tile != null && bindings.get(tile.getClass()) == binding ? tile : null;
    }

    public static void apply(Visual visual, TileEntity display) {
        var binding = BY_ID.get(visual.provider());
        if (binding != null && bindings.get(display.getClass()) == binding) binding.apply(display, visual.data());
    }

    public static boolean reusable(TileEntity display, String provider) {
        var binding = BY_ID.get(provider);
        return binding != null && bindings.get(display.getClass()) == binding
            && binding.adapter()
                .reusable();
    }

    public static boolean animate(TileEntity display) {
        var binding = bindings.get(display.getClass());
        return binding != null && binding.animate(display);
    }

    public static S24PacketBlockAction initialBlockEvent(TileEntity server) {
        var binding = bindings.get(server.getClass());
        if (binding == null || server.isInvalid() || server.getWorldObj() == null || server.getWorldObj().isRemote)
            return null;
        try {
            return binding.initialBlockEvent(server);
        } catch (RuntimeException | LinkageError failure) {
            warn(server, failure);
            return null;
        }
    }

    public static boolean initializeAnimation(TileEntity live, TileEntity preview, int event, int value) {
        var binding = bindings.get(live.getClass());
        if (binding == null || live.isInvalid() || live.getWorldObj() == null || !live.getWorldObj().isRemote)
            return false;
        try {
            if (preview != null && (preview.getClass() != live.getClass() || preview.isInvalid()
                || preview.getWorldObj() == null
                || !preview.getWorldObj().isRemote
                || preview.getWorldObj() == live.getWorldObj()
                || preview.xCoord != live.xCoord
                || preview.yCoord != live.yCoord
                || preview.zCoord != live.zCoord)) preview = null;
            return binding.initializeAnimation(live, preview, event, value);
        } catch (RuntimeException | LinkageError failure) {
            warn(live, failure);
            return false;
        }
    }

    private static void warn(TileEntity tile, Throwable failure) {
        if (EVENT_WARNINGS.add(tile.getClass()))
            ImmersivePortals.LOG.warn("Skipping an incompatible landing action for {}", tile.getClass(), failure);
    }
}
