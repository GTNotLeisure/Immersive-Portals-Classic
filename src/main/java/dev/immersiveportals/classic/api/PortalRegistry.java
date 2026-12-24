package dev.immersiveportals.classic.api;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.WeakHashMap;
import java.util.function.Consumer;

import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.world.World;
import net.minecraft.world.WorldSavedData;
import net.minecraftforge.common.DimensionManager;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.common.util.Constants;

import dev.immersiveportals.classic.ImmersivePortals;
import dev.immersiveportals.classic.config.PortalConfig;
import dev.immersiveportals.classic.core.math.Box3D;
import dev.immersiveportals.classic.core.math.Vec3D;
import dev.immersiveportals.classic.core.plan.PortalSource;
import dev.immersiveportals.classic.core.portal.PortalSpecCodec;
import dev.immersiveportals.classic.portal.PortalIndex;

public class PortalRegistry extends WorldSavedData {

    private static final String STORAGE = "ipclassic_portals";
    private final PortalIndex index = new PortalIndex();
    private final Map<UUID, Binding> bindings = new HashMap<>();
    private final Map<UUID, Long> versions = new HashMap<>();
    private final Map<UUID, Set<Watch>> watches = new HashMap<>();
    private final List<NBTTagCompound> unreadable = new ArrayList<>();
    private long revision;

    public PortalRegistry(String name) {
        super(name);
    }

    public static PortalRegistry get(World world) {
        if (world.isRemote) throw new IllegalArgumentException("Expected a server world");
        var data = (PortalRegistry) world.loadItemData(PortalRegistry.class, STORAGE);
        if (data == null) {
            data = new PortalRegistry(STORAGE);
            world.setItemData(STORAGE, data);
        }
        return data;
    }

    public long revision() {
        return revision;
    }

    public long revision(UUID id) {
        return versions.getOrDefault(id, -1L);
    }

    public Collection<PortalGroup> groups() {
        return index.groups();
    }

    public PortalGroup find(UUID id) {
        return index.find(id);
    }

    /**
     * Return the immutable indexed faces of this group, or an empty list if it is absent or replaced.
     */
    public List<PortalFace> faces(PortalGroup group) {
        return index.faces(group);
    }

    /**
     * A removed opening has no live faces, even if a provider later registers the same group instance.
     */
    public boolean current(PortalFace face) {
        return face != null && index.face(
            face.group()
                .id(),
            face.role()) == face;
    }

    /*
     * Retain the handle to watch this group instance until removal or replacement. Stale groups return null.
     */
    public Watch watch(PortalGroup group, Runnable onChange) {
        if (find(group.id()) != group) return null;
        Objects.requireNonNull(onChange);
        var members = watches.computeIfAbsent(group.id(), id -> Collections.newSetFromMap(new WeakHashMap<>()));
        var watch = new Watch(group.id(), members, onChange);
        members.add(watch);
        return watch;
    }

    public class Watch implements AutoCloseable {

        private final UUID id;
        private final Set<Watch> members;
        private Runnable onChange;

        private Watch(UUID id, Set<Watch> members, Runnable onChange) {
            this.id = id;
            this.members = members;
            this.onChange = onChange;
        }

        public boolean active() {
            /*
             * Retire the entire set before callbacks can query or cancel another handle.
             */
            return onChange != null && watches.get(id) == members;
        }

        @Override
        public void close() {
            if (active() && members.remove(this) && members.isEmpty()) watches.remove(id);
            onChange = null;
        }

        private void expire() {
            var callback = onChange;
            onChange = null;
            if (callback == null) return;
            try {
                callback.run();
            } catch (RuntimeException | LinkageError failure) {
                ImmersivePortals.LOG.error("An observer failed while releasing portal group {}", id, failure);
            }
        }
    }

    public PortalSource source(UUID viewer, Consumer<PortalGroup> observer) {
        return (dimension, area) -> index.portalsIn(dimension, area, viewer, observer);
    }

    public List<PortalFace> nearby(int dimension, Vec3D center, double radius) {
        return index.nearby(dimension, center, radius);
    }

    public boolean hasFaces(int dimension) {
        return index.hasFaces(dimension);
    }

    public List<PortalIndex.WeatherFace> weather(int dimension) {
        return index.weather(dimension);
    }

    public List<PortalIndex.WeatherFace> weather(int dimension, int x, int z) {
        return index.weather(dimension, x, z);
    }

    public List<PortalFace> facesIn(int dimension, Box3D area) {
        return index.facesIn(dimension, area);
    }

    public boolean canEdit(EntityPlayer player, PortalGroup group) {
        if (group != null && group.attached()) return false;
        if (player.canCommandSenderUseCommand(2, "ipr")) return true;
        return PortalConfig.creativeEditing && player.capabilities.isCreativeMode
            && (group == null || player.getUniqueID()
                .equals(
                    group.primary()
                        .owner()));
    }

    /**
     * Publish an ephemeral group. Keep the returned handle until both native endpoints are gone.
     * An old handle can never remove a later binding, even when the provider reuses a group ID.
     */
    public Binding bind(PortalGroup group) {
        if (!group.attached()) throw new IllegalArgumentException("A binding needs a provider");
        if (find(group.id()) != null) throw new IllegalArgumentException("Duplicate portal group");
        validateDimensions(group);
        var binding = new Binding(group);
        index.put(group);
        bindings.put(group.id(), binding);
        changed(null, group);
        return binding;
    }

    public class Binding implements AutoCloseable {

        private PortalGroup current;

        private Binding(PortalGroup group) {
            current = group;
        }

        public PortalGroup group() {
            return current;
        }

        public boolean active() {
            return current != null && bindings.get(current.id()) == this && find(current.id()) == current;
        }

        public void replace(PortalGroup group) {
            if (!active()) throw new IllegalStateException("Inactive portal binding");
            if (!group.attached() || !group.id()
                .equals(current.id())
                || !group.attachment()
                    .provider()
                    .equals(
                        current.attachment()
                            .provider())) {
                throw new IllegalArgumentException("Cannot change a binding's identity");
            }
            if (group.equals(current)) return;
            validateDimensions(group);
            var previous = current;
            index.put(group);
            current = group;
            changed(previous, group);
        }

        @Override
        public void close() {
            if (!active()) return;
            bindings.remove(current.id());
            var previous = index.remove(current.id());
            current = null;
            changed(previous, null);
        }
    }

    public void create(PortalGroup group) {
        if (group.attached()) throw new IllegalArgumentException("Use bind for a managed portal");
        if (find(group.id()) != null) throw new IllegalArgumentException("Duplicate portal group");
        update(null, group);
    }

    public void replace(PortalGroup group) {
        var previous = find(group.id());
        if (previous == null) throw new IllegalArgumentException("Unknown portal group");
        if (previous.attached() || group.attached()) throw new IllegalArgumentException("Managed portal");
        if (!previous.equals(group)) update(previous, group);
    }

    public boolean remove(UUID id) {
        var previous = find(id);
        if (previous == null || previous.attached()) return false;
        index.remove(id);
        changed(previous, null);
        return true;
    }

    private static void validateDimensions(PortalGroup group) {
        if (!DimensionManager.isDimensionRegistered(group.dimension()) || !DimensionManager.isDimensionRegistered(
            Integer.parseInt(
                group.primary()
                    .targetDimension()))) {
            throw new IllegalArgumentException("Unregistered portal dimension");
        }
    }

    private void update(PortalGroup previous, PortalGroup group) {
        validateDimensions(group);
        index.put(group);
        changed(previous, group);
    }

    private void changed(PortalGroup previous, PortalGroup current) {
        revision++;
        if (current == null) versions.remove(previous.id());
        else versions.put(current.id(), revision);
        if (!(current == null ? previous : current).attached()) markDirty();
        if (previous != null) {
            var retired = watches.remove(previous.id());
            if (retired != null) retired.forEach(Watch::expire);
        }
        // The edit is already committed. A failing observer must not strand the provider without its handle.
        try {
            MinecraftForge.EVENT_BUS.post(new PortalChangeEvent(this, previous, current));
        } catch (RuntimeException | LinkageError failure) {
            var id = current == null ? previous.id() : current.id();
            ImmersivePortals.LOG.error("An observer failed after changing portal group {}", id, failure);
        }
    }

    @Override
    public void readFromNBT(NBTTagCompound root) {
        var retired = List.copyOf(watches.values());
        watches.clear();
        bindings.clear();
        versions.clear();
        revision = Math.max(revision, root.getLong("Revision"));
        index.clear();
        unreadable.clear();
        var groups = root.getTagList("Groups", Constants.NBT.TAG_COMPOUND);
        for (int i = 0; i < groups.tagCount(); i++) {
            var tag = groups.getCompoundTagAt(i);
            try {
                var primary = PortalSpecCodec.decode(tag.getByteArray("Primary"));
                var group = new PortalGroup(
                    tag.getInteger("Dimension"),
                    primary,
                    tag.getBoolean("TwoWay"),
                    tag.getBoolean("TwoSided"));
                if (find(group.id()) != null) throw new IllegalArgumentException("Duplicate portal group");
                index.put(group);
                long version = tag.getLong("Revision");
                revision = Math.max(revision, version);
                versions.put(group.id(), version);
            } catch (IllegalArgumentException ex) {
                unreadable.add(tag);
                ImmersivePortals.LOG.warn("Preserving unreadable portal group at index {}", i, ex);
            }
        }
        revision++;
        for (var group : retired) group.forEach(Watch::expire);
    }

    @Override
    public void writeToNBT(NBTTagCompound root) {
        root.setLong("Revision", revision);
        var tags = new NBTTagList();
        for (var group : groups()) {
            if (group.attached()) continue;
            var tag = new NBTTagCompound();
            tag.setLong("Revision", revision(group.id()));
            tag.setInteger("Dimension", group.dimension());
            tag.setBoolean("TwoWay", group.twoWay());
            tag.setBoolean("TwoSided", group.twoSided());
            tag.setByteArray("Primary", PortalSpecCodec.encode(group.primary()));
            tags.appendTag(tag);
        }
        unreadable.forEach(tags::appendTag);
        root.setTag("Groups", tags);
    }
}
