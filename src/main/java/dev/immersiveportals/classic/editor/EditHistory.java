package dev.immersiveportals.classic.editor;

import java.util.ArrayDeque;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;

import net.minecraft.command.CommandException;
import net.minecraft.entity.player.EntityPlayer;

import dev.immersiveportals.classic.api.PortalGroup;
import dev.immersiveportals.classic.api.PortalRegistry;
import dev.immersiveportals.classic.core.portal.PortalFlags;

public class EditHistory {

    private static final Map<PortalRegistry, Map<UUID, ArrayDeque<Change>>> WORLDS = new WeakHashMap<>();
    private static final int MAX_PLAYERS = 128;
    private static final int MAX_CHANGES = 12;

    private record Change(PortalGroup before, PortalGroup after) {}

    private EditHistory() {}

    public static void record(EntityPlayer player, PortalGroup before, PortalGroup after) {
        if (before == after || before != null && before.primary()
            .hasFlag(PortalFlags.FRAME_BOUND)) return;
        var registry = PortalRegistry.get(player.worldObj);
        var players = WORLDS.computeIfAbsent(registry, key -> new LinkedHashMap<>(16, 0.75F, true));
        var changes = players.computeIfAbsent(player.getUniqueID(), key -> new ArrayDeque<>());
        if (players.size() > MAX_PLAYERS) players.remove(
            players.keySet()
                .iterator()
                .next());
        changes.addFirst(new Change(before, after));
        if (changes.size() > MAX_CHANGES) changes.removeLast();
    }

    public static void undo(EntityPlayer player) {
        var registry = PortalRegistry.get(player.worldObj);
        var players = WORLDS.get(registry);
        var pending = players == null ? null : players.get(player.getUniqueID());
        if (pending == null || pending.isEmpty()) throw new CommandException("ipclassic.error.history");
        var change = pending.getFirst();
        var group = change.after() == null ? change.before() : change.after();
        PortalEdit.requirePermission(registry, player, group);
        if (registry.find(group.id()) != change.after()) {
            pending.removeFirst();
            throw new CommandException("ipclassic.error.changed");
        }
        if (change.before() == null) {
            registry.remove(group.id());
        } else if (change.after() == null) {
            registry.create(change.before());
        } else {
            registry.replace(change.before());
        }
        pending.removeFirst();
        PortalEdit.notifyPlayer(player, "undo", PortalEdit.shortId(group));
    }
}
