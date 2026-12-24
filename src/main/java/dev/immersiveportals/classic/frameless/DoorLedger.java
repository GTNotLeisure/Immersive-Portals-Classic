package dev.immersiveportals.classic.frameless;

import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Predicate;

import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.world.WorldSavedData;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.util.Constants;

import com.google.common.collect.HashMultimap;
import com.google.common.collect.SetMultimap;

import dev.immersiveportals.classic.ImmersivePortals;
import dev.immersiveportals.classic.api.PortalGroup;
import dev.immersiveportals.classic.api.PortalRegistry;
import dev.immersiveportals.classic.editor.EditorMessage;

public class DoorLedger extends WorldSavedData {

    private static final String KEY = "ipclassic_anchors";
    private final Map<UUID, DoorEndpoint> pending = new LinkedHashMap<>();
    private final Map<UUID, Shot> shots = new HashMap<>();
    private final Map<UUID, Map<UUID, DoorEndpoint>> owners = new HashMap<>();
    private final SetMultimap<Region, DoorEndpoint> regions = HashMultimap.create();
    private final Collection<DoorEndpoint> waiting = Collections.unmodifiableCollection(pending.values());

    private record Shot(UUID id, int revision, long generation) {}

    private record Region(int dimension, int x, int z) {

        private Region(DoorSite site) {
            this(site.dimension(), site.x() >> 6, site.z() >> 6);
        }
    }

    public DoorLedger(String name) {
        super(name);
    }

    public static DoorLedger get(WorldServer world) {
        var data = (DoorLedger) world.loadItemData(DoorLedger.class, KEY);
        if (data == null) {
            data = new DoorLedger(KEY);
            world.setItemData(KEY, data);
        }
        return data;
    }

    public Collection<DoorEndpoint> waiting() {
        return waiting;
    }

    public Collection<DoorEndpoint> owned(UUID owner) {
        var entries = owners.get(owner);
        return entries == null ? List.of() : Collections.unmodifiableCollection(entries.values());
    }

    public boolean nearby(int dimension, int x, int z, int range, Predicate<DoorEndpoint> visit) {
        if (regions.isEmpty()) return false;
        int x0 = (x - range) >> 6, x1 = (x + range) >> 6;
        int z0 = (z - range) >> 6, z1 = (z + range) >> 6;
        for (int bx = x0; bx <= x1; bx++) {
            for (int bz = z0; bz <= z1; bz++) {
                for (var door : regions.get(new Region(dimension, bx, bz))) {
                    var site = door.site();
                    if (Math.abs(site.x() - x) <= range && Math.abs(site.z() - z) <= range && visit.test(door))
                        return true;
                }
            }
        }
        return false;
    }

    public boolean obstructs(DoorSite site, DoorSettings settings, boolean centered, UUID editing, UUID partner) {
        if (pending.isEmpty()) return false;
        var proposed = new DoorFootprint(site, settings, centered);
        return nearby(
            site.dimension(),
            site.x(),
            site.z(),
            18,
            door -> !door.id()
                .equals(editing)
                && !door.id()
                    .equals(partner)
                && Math.abs(
                    site.y() - door.site()
                        .y())
                    <= 18
                && proposed.overlaps(new DoorFootprint(door.site(), door.settings(), door.centered())));
    }

    public DoorEndpoint find(UUID id) {
        return pending.get(id);
    }

    public void add(DoorEndpoint door) {
        if (door.other() != null) throw new IllegalArgumentException("Only a pending door belongs to the ledger");
        index(door);
        if (door.launcher()) shots.put(door.owner(), new Shot(door.id(), 0, 0));
        markDirty();
    }

    /*
     * Preserve placement order across tuning and persistence. Editing an older opening keeps its place.
     */
    private void index(DoorEndpoint door) {
        var old = pending.put(door.id(), door);
        if (old != null) unindex(
            old,
            old.owner()
                .equals(door.owner()));
        regions.put(new Region(door.site()), door);
        owners.computeIfAbsent(door.owner(), ignored -> new LinkedHashMap<>())
            .put(door.id(), door);
    }

    private void unindex(DoorEndpoint door, boolean replacing) {
        regions.remove(new Region(door.site()), door);
        if (!replacing) {
            var entries = owners.get(door.owner());
            entries.remove(door.id());
            if (entries.isEmpty()) owners.remove(door.owner());
        }
        shots.remove(door.owner(), new Shot(door.id(), 0, 0));
    }

    public void remove(DoorEndpoint door) {
        if (door != null && pending.get(door.id()) == door) {
            pending.remove(door.id());
            unindex(door, false);
            markDirty();
        }
    }

    /**
     * Publish one complete registry edit before retiring either pending endpoint. A post-change listener
     * can throw after the index has committed or replace the group during notification.
     */
    public boolean publish(PortalRegistry registry, PortalGroup before, PortalGroup after, DoorEndpoint... consumed) {
        UUID id = after == null ? before.id() : after.id();
        if (registry.find(id) != before) return false;
        for (var door : consumed) {
            if (door != null && door.other() == null && pending.get(door.id()) != door) return false;
        }
        long expected = Objects.equals(before, after) ? registry.revision(id) : registry.revision() + 1;
        try {
            if (after == null) registry.remove(id);
            else if (before == null) registry.create(after);
            else registry.replace(after);
        } catch (RuntimeException | LinkageError failure) {
            ImmersivePortals.LOG.warn("Error publishing portal group {}", id, failure);
        }
        var actual = registry.find(id);
        // A listener can install a different definition at the same ID. It now owns that ID.
        if (actual != null) remove(pending.get(id));
        if (!Objects.equals(actual, after) || actual != null && registry.revision(id) != expected) return false;
        for (var door : consumed) remove(door);
        return true;
    }

    public void launched(DoorEndpoint link, PortalRegistry registry) {
        shots.put(
            link.owner(),
            new Shot(link.id(), EditorMessage.version(registry.find(link.id())), registry.revision(link.id())));
        markDirty();
    }

    public DoorEndpoint pendingLauncher(UUID owner) {
        var shot = shots.get(owner);
        if (shot == null) return null;
        var pendingShot = pending.get(shot.id());
        return pendingShot != null && pendingShot.launcher()
            && pendingShot.owner()
                .equals(owner) ? pendingShot : null;
    }

    public DoorEndpoint launcher(UUID player, PortalRegistry registry) {
        var shot = shots.get(player);
        if (shot == null) return null;
        var endpoint = pending.get(shot.id());
        if (endpoint == null) {
            var group = registry.find(shot.id());
            if (group != null && registry.revision(shot.id()) == shot.generation()
                && EditorMessage.version(group) == shot.revision()) endpoint = DoorEndpoint.from(group, false);
        }
        if (endpoint != null && endpoint.launcher()
            && endpoint.owner()
                .equals(player))
            return endpoint;
        shots.remove(player);
        markDirty();
        return null;
    }

    public void clearLauncher(UUID owner) {
        if (shots.remove(owner) != null) markDirty();
    }

    @Override
    public void readFromNBT(NBTTagCompound tag) {
        pending.clear();
        regions.clear();
        owners.clear();
        shots.clear();
        var list = tag.getTagList("Singles", Constants.NBT.TAG_COMPOUND);
        for (int i = 0; i < list.tagCount(); i++) {
            var data = list.getCompoundTagAt(i);
            var site = DoorSite.read(data.getCompoundTag("Site"));
            if (site == null) continue;
            var id = uuid(data, "Id");
            var door = new DoorEndpoint(
                id,
                uuid(data, "Owner"),
                site,
                null,
                DoorSettings.read(data, DoorSettings.ANCHOR),
                false,
                data.getBoolean("Private"));
            index(door);
        }
        var links = tag.getTagList("Launchers", Constants.NBT.TAG_COMPOUND);
        for (int i = 0; i < links.tagCount(); i++) {
            var data = links.getCompoundTagAt(i);
            shots.put(
                uuid(data, "Owner"),
                new Shot(uuid(data, "Id"), data.getInteger("Revision"), data.getLong("Generation")));
        }
    }

    @Override
    public void writeToNBT(NBTTagCompound tag) {
        var list = new NBTTagList();
        for (var door : pending.values()) {
            var data = new NBTTagCompound();
            uuid(data, "Id", door.id());
            uuid(data, "Owner", door.owner());
            data.setTag(
                "Site",
                door.site()
                    .tag());
            if (door.personal()) data.setBoolean("Private", true);
            door.settings()
                .write(data);
            list.appendTag(data);
        }
        tag.setTag("Singles", list);
        var links = new NBTTagList();
        shots.forEach((owner, shot) -> {
            var data = new NBTTagCompound();
            uuid(data, "Owner", owner);
            uuid(data, "Id", shot.id());
            data.setInteger("Revision", shot.revision());
            data.setLong("Generation", shot.generation());
            links.appendTag(data);
        });
        tag.setTag("Launchers", links);
    }

    private static UUID uuid(NBTTagCompound data, String key) {
        return new UUID(data.getLong(key + "Most"), data.getLong(key + "Least"));
    }

    private static void uuid(NBTTagCompound data, String key, UUID id) {
        data.setLong(key + "Most", id.getMostSignificantBits());
        data.setLong(key + "Least", id.getLeastSignificantBits());
    }
}
