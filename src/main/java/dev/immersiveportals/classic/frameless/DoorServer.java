package dev.immersiveportals.classic.frameless;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.item.ItemStack;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.DimensionManager;

import dev.immersiveportals.classic.ImmersivePortals;
import dev.immersiveportals.classic.api.PortalGroup;
import dev.immersiveportals.classic.api.PortalRegistry;
import dev.immersiveportals.classic.api.PortalStats;
import dev.immersiveportals.classic.core.math.Vec3D;
import dev.immersiveportals.classic.editor.EditHistory;
import dev.immersiveportals.classic.editor.PortalAnchor;
import dev.immersiveportals.classic.frameless.DoorEffect.Phase;
import dev.immersiveportals.classic.frameless.DoorPanel.Destination;
import dev.immersiveportals.classic.frameless.DoorPanel.Partner;
import dev.immersiveportals.classic.frameless.DoorReply.Status;
import dev.immersiveportals.classic.frameless.DoorRequest.Action;
import dev.immersiveportals.classic.frameless.DoorRequest.Intent;
import dev.immersiveportals.classic.frameless.DoorTool.Kind;
import dev.immersiveportals.classic.net.PortalNetwork;

public class DoorServer {

    private static final Map<UUID, Session> SESSIONS = new LinkedHashMap<>();
    private static final DoorWork<Session> SEARCHES = new DoorWork<>();

    private static class Session implements AutoCloseable {

        private final EntityPlayerMP player;
        private final ItemStack stack;
        private final int slot;
        private final DoorPanel panel;
        private final DoorEndpoint original;
        private final PortalGroup group;
        private final long revision;
        private final Map<UUID, DoorEndpoint> partners;
        private final int opened;
        private DoorSearch search;
        private Intent pending;
        private int started;

        private Session(EntityPlayerMP player, DoorPanel panel, DoorEndpoint original, PortalGroup group,
            Map<UUID, DoorEndpoint> partners) {
            this.player = player;
            stack = player.getHeldItem();
            slot = player.inventory.currentItem;
            this.panel = panel;
            this.original = original;
            this.group = group;
            revision = group == null ? -1
                : PortalRegistry.get(player.worldObj)
                    .revision(group.id());
            this.partners = partners;
            opened = now();
        }

        private boolean valid() {
            if (!player.isEntityAlive() || player.inventory.currentItem != slot
                || player.getHeldItem() != stack
                || player.playerNetServerHandler == null
                || player.playerNetServerHandler.playerEntity != player
                || !player.playerNetServerHandler.netManager.isChannelOpen()
                || !DoorAccess.local(player, panel.site())) return false;
            var registry = PortalRegistry.get(player.worldObj);
            if (!registry.canEdit(player, group)) return false;
            if (group != null) return registry.find(group.id()) == group && registry.revision(group.id()) == revision;
            return original == null || DoorLedger.get(player.getServerForPlayer())
                .find(original.id()) == original;
        }

        @Override
        public void close() {
            if (search != null) search.close();
            search = null;
            pending = null;
        }
    }

    private DoorServer() {}

    private static int now() {
        return MinecraftServer.getServer()
            .getTickCounter();
    }

    public static void reply(EntityPlayerMP player, Status status, long token) {
        PortalNetwork.send(new DoorReply(status, token), player);
    }

    public static void handle(EntityPlayerMP player, Intent request) {
        if (request.action() == Action.CANCEL) {
            var owner = player.getUniqueID();
            var current = SESSIONS.get(owner);
            if (current != null && current.player == player
                && current.panel.token() == request.token()
                && SESSIONS.remove(owner, current)) current.close();
            return;
        }
        var tool = DoorTool.held(player);
        if (tool == null || !player.isEntityAlive() || player.inventory.currentItem != request.slot()) return;
        var registry = PortalRegistry.get(player.worldObj);
        if (!registry.canEdit(player, null) || !DoorAccess.enabled(player.dimension)) {
            reply(player, Status.DENIED, request.token());
            return;
        }
        if (request.action() == Action.CONFIGURE) {
            tool.configure(player, request);
            return;
        }
        if (tool.kind() == Kind.LAUNCHER) {
            DoorFlights.handle(player, tool, request);
            return;
        }
        if (tool.kind() == Kind.ANCHOR && request.action() == Action.CLEAR) {
            clearAnchor(player);
            return;
        }
        if (request.action() == Action.OPEN || request.action() == Action.SELECT) {
            if (request.action() == Action.SELECT && tool.kind() != Kind.TUNER) return;
            open(player, tool, request.action() == Action.SELECT, request.token());
            return;
        }
        var session = SESSIONS.get(player.getUniqueID());
        if (session == null || session.panel.token() != request.token()
            || session.player != player
            || !session.valid()
            || session.panel.tuning() != (tool.kind() == Kind.TUNER)) {
            reply(player, Status.CHANGED, request.token());
            return;
        }
        if (session.search != null) return;
        Status result = switch (request.action()) {
            case REMOVE, UNLINK -> detach(session, request.action() == Action.UNLINK);
            case APPLY -> apply(session, request);
            default -> Status.DENIED;
        };
        if (result != Status.BUSY) finish(session, result);
    }

    private static void clearAnchor(EntityPlayerMP player) {
        var registry = PortalRegistry.get(player.worldObj);
        double range = DoorPlacement.MAX_DISTANCE + 1;
        var hit = PortalAnchor
            .select(player, registry.nearby(player.dimension, PortalAnchor.eye(player), range), false, range);
        if (hit != null) {
            var group = hit.group();
            var target = DoorEndpoint.from(group, PortalAnchor.atExit(hit.role()));
            if (target == null || target.launcher()
                || !target.owner()
                    .equals(player.getUniqueID())
                || !registry.canEdit(player, group)) {
                reply(player, Status.DENIED, 0);
                return;
            }
            reply(player, closePair(player, target, group, false) ? Status.REMOVED : Status.CHANGED, 0);
            return;
        }
        var stack = player.getHeldItem();
        var id = DoorTool.selected(stack);
        var ledger = DoorLedger.get(player.getServerForPlayer());
        var door = id == null ? null : ledger.find(id);
        if (door == null || door.launcher()
            || !door.owner()
                .equals(player.getUniqueID())
            || !door.site()
                .equals(DoorTool.savedSite(stack))) {
            reply(player, Status.MISSING, 0);
            return;
        }
        ledger.remove(door);
        DoorTool.remember(stack, null);
        changed(player);
        DoorEffect.emit(door, Phase.FADE);
        reply(player, Status.REMOVED, 0);
    }

    private static DoorEndpoint aimed(EntityPlayerMP player) {
        var world = player.getServerForPlayer();
        var registry = PortalRegistry.get(world);
        var eye = PortalAnchor.eye(player);
        var hit = PortalAnchor.select(player, registry.nearby(player.dimension, eye, PortalAnchor.RANGE), false);
        var target = hit == null ? null : DoorEndpoint.from(hit.group(), PortalAnchor.atExit(hit.role()));
        var aim = DoorAim.tuning(player, hit);
        double best = aim.limit();
        for (var door : DoorLedger.get(world)
            .owned(player.getUniqueID())) {
            var site = door.site();
            if (site.dimension() != player.dimension || door.launcher()
                || Math.abs(eye.x() - site.x()) > PortalAnchor.RANGE + 16
                || Math.abs(eye.z() - site.z()) > PortalAnchor.RANGE + 16) continue;
            var frame = site.frame(door.settings(), door.centered());
            double distance = aim.distance(frame, site.shape(door.settings(), door.centered(), false));
            if (distance > best) continue;
            target = door;
            best = distance;
        }
        return target != null && target.owner()
            .equals(player.getUniqueID()) && !target.launcher() ? target : null;
    }

    private static DoorEndpoint selection(EntityPlayerMP player) {
        var stack = player.getHeldItem();
        var id = DoorTool.selected(stack);
        if (id == null) return null;
        var world = player.getServerForPlayer();
        var waiting = DoorLedger.get(world)
            .find(id);
        var selected = waiting != null ? waiting
            : DoorEndpoint.from(
                PortalRegistry.get(world)
                    .find(id),
                false);
        return DoorAccess.remembered(player, selected);
    }

    private static void open(EntityPlayerMP player, DoorTool tool, boolean select, long request) {
        var owner = player.getUniqueID();
        var previous = SESSIONS.get(owner);
        if (previous != null && previous.search != null) {
            reply(player, Status.BUSY, request);
            return;
        }
        var stack = player.getHeldItem();
        var world = player.getServerForPlayer();
        var registry = PortalRegistry.get(world);
        DoorEndpoint door = null;
        var settings = tool.settings(stack);
        DoorSite site;
        if (tool.kind() == Kind.TUNER) {
            door = aimed(player);
            if (select) {
                if (previous != null && SESSIONS.remove(owner, previous)) previous.close();
                reply(player, select(player, stack, door), 0);
                return;
            }
            if (door == null) door = selection(player);
            if (door == null) {
                reply(player, Status.MISSING, request);
                return;
            }
            settings = door.settings();
            site = door.site();
        } else {
            var aim = DoorAim.anchor(player, settings);
            if (aim == null) {
                reply(player, Status.UNLOADED, request);
                return;
            }
            if (!DoorAccess.allowAim(player, aim)) {
                reply(player, Status.DENIED, request);
                return;
            }
            site = aim.site();
        }
        if (!DoorAccess.local(player, site)) {
            reply(player, Status.BLOCKED, request);
            return;
        }
        var partners = new HashMap<UUID, DoorEndpoint>();
        var candidates = new ArrayList<Partner>();
        UUID id = door == null ? null : door.id();
        var other = door == null ? null : door.other();
        boolean reverse = door != null && door.reverse();
        var worlds = worlds(player.dimension, other, reverse);
        if (other == null) {
            var available = DoorLedger.get(world)
                .owned(owner);
            var choices = candidates(world, site, id, worlds, available);
            for (var destination : worlds) {
                var nearest = choices.get(destination.dimension());
                if (nearest == null) continue;
                for (var choice : nearest) {
                    var p = choice.door();
                    partners.put(p.id(), p);
                    candidates.add(new Partner(p.id(), p.site(), p.settings()));
                }
            }
        }
        long token = UUID.randomUUID()
            .getLeastSignificantBits();
        if (token == 0) token = 1;
        var panel = new DoorPanel(token, id, site, other, settings, reverse, worlds, candidates);
        var session = new Session(player, panel, door, id == null ? null : registry.find(id), partners);
        if (previous != null) previous.close();
        SESSIONS.put(owner, session);
        PortalNetwork.send(new DoorReply(panel, request), player);
    }

    /*
     * A panel may remember an endpoint for later tuning. Only a deliberate first selection arms a direct link.
     */
    private static Status select(EntityPlayerMP player, ItemStack stack, DoorEndpoint target) {
        if (target != null && (target.other() != null || !DoorAccess.local(player, target.site())))
            return Status.CHANGED;
        var firstId = DoorTool.pairing(stack);
        if (target == null || target.id()
            .equals(firstId)) {
            DoorTool.remember(stack, null);
            changed(player);
            return Status.RELEASED;
        }
        if (firstId == null) {
            DoorTool.remember(stack, target);
            changed(player);
            return Status.SELECTED;
        }
        var ledger = DoorLedger.get(player.getServerForPlayer());
        var first = ledger.find(firstId);
        var owner = player.getUniqueID();
        if (first == null || first.launcher()
            || !first.owner()
                .equals(owner)
            || !first.site()
                .equals(DoorTool.savedSite(stack))
            || !target.owner()
                .equals(owner)
            || target.launcher()
            || ledger.find(target.id()) != target) return Status.CHANGED;
        var settings = first.settings();
        if (!settings.pair()) settings = settings.step(3, 1);
        var door = new DoorEndpoint(
            firstId,
            owner,
            first.site(),
            target.site(),
            settings,
            false,
            first.personal() || target.personal());
        int slot = player.inventory.currentItem;
        var result = DoorAccess.check(player, door.opposite(), target.id());
        if (result != Status.OK) return result;
        var registry = PortalRegistry.get(player.worldObj);
        if (!player.isEntityAlive() || player.inventory.currentItem != slot
            || player.getHeldItem() != stack
            || !DoorAccess.local(player, target.site())
            || !registry.canEdit(player, null)
            || !firstId.equals(DoorTool.pairing(stack))
            || !first.site()
                .equals(DoorTool.savedSite(stack)))
            return Status.CHANGED;
        if (!publish(player, ledger, registry, null, first, door, target)) return Status.CHANGED;
        DoorTool.remember(stack, null);
        changed(player);
        return Status.PAIRED;
    }

    private record Candidate(DoorEndpoint door, double distance) {}

    /** Keep at most four candidates per selectable world. Listing sleepers never starts a dimension. */
    private static Map<Integer, List<Candidate>> candidates(WorldServer source, DoorSite site, UUID id,
        List<Destination> worlds, Collection<DoorEndpoint> available) {
        var result = new HashMap<Integer, List<Candidate>>();
        if (available.isEmpty()) return result;
        var origins = new HashMap<Integer, Vec3D>();
        var here = site.base();
        for (var world : worlds) {
            int dimension = world.dimension();
            if (!world.available() || id == null && dimension != site.dimension()) continue;
            var target = DimensionManager.getWorld(dimension);
            double scale = target == null ? 1
                : source.provider.getMovementFactor() / target.provider.getMovementFactor();
            origins.put(
                dimension,
                scale > 0 && Double.isFinite(scale) ? new Vec3D(here.x() * scale, here.y(), here.z() * scale) : here);
        }
        var order = Comparator.comparingDouble(Candidate::distance)
            .thenComparing(
                c -> c.door()
                    .id());
        Candidate newest = null;
        for (var door : available) {
            if (door.launcher() || door.id()
                .equals(id)) continue;
            int dimension = door.site()
                .dimension();
            var origin = origins.get(dimension);
            if (origin == null) continue;
            var nearest = result.computeIfAbsent(dimension, ignored -> new ArrayList<>(DoorPanel.MAX_PARTNERS));
            var candidate = new Candidate(
                door,
                origin.distanceSquaredTo(
                    door.site()
                        .base()));
            if (id == null) newest = candidate;
            int position = 0;
            while (position < nearest.size() && order.compare(nearest.get(position), candidate) < 0) position++;
            if (position == DoorPanel.MAX_PARTNERS) continue;
            if (nearest.size() == DoorPanel.MAX_PARTNERS) nearest.remove(nearest.size() - 1);
            nearest.add(position, candidate);
        }
        if (newest != null) {
            var local = result.get(site.dimension());
            local.remove(newest);
            if (local.size() == DoorPanel.MAX_PARTNERS) local.remove(local.size() - 1);
            local.add(0, newest);
        }
        return result;
    }

    private static List<Destination> worlds(int current, DoorSite other, boolean reverse) {
        var result = new ArrayList<Destination>();
        boolean locked = other != null && (reverse || other.dimension() == current);
        result.add(new Destination(current, other == null || other.dimension() == current));
        if (other != null && other.dimension() != current)
            result.add(new Destination(other.dimension(), DoorAccess.enabled(other.dimension())));
        Arrays.stream(DimensionManager.getStaticDimensionIDs())
            .filter(id -> id != current && (other == null || id != other.dimension()))
            .sorted(Comparator.comparingInt(id -> id == -1 ? Integer.MIN_VALUE : id == 1 ? Integer.MIN_VALUE + 1 : id))
            .limit(DoorPanel.MAX_WORLDS - result.size())
            .forEach(id -> result.add(new Destination(id, !locked && DoorAccess.enabled(id))));
        return result;
    }

    private static Status apply(Session session, Intent intent) {
        var panel = session.panel;
        var settings = panel.effective(intent.destination(), intent.settings());
        if (panel.tuning() && settings.border() != panel.settings()
            .border()) return Status.CHANGED;
        if (settings.range() > 12 || panel.worlds()
            .stream()
            .noneMatch(w -> w.available() && w.dimension() == intent.destination())
            || !DoorAccess.enabled(intent.destination())) return Status.WORLD;
        var partner = session.partners.get(intent.partner());
        if (intent.partner() != null && (partner == null || partner.site()
            .dimension() != intent.destination() || !settings.pair() || panel.linked())) return Status.CHANGED;
        if (panel.linked() && panel.other()
            .dimension() == intent.destination()) return commit(session, intent, panel.other(), null);
        if (partner != null) return commit(session, intent, partner.site(), partner);
        if (intent.destination() == panel.site()
            .dimension()) return panel.linked() ? Status.WORLD : commit(session, intent, null, null);
        var source = DoorAccess
            .inspect(session.player, panel.site(), settings, DoorSite.centered(panel.site(), null), panel.id());
        if (source != Status.OK) return source;
        session.pending = intent;
        session.search = new DoorSearch(panel.site(), settings, intent.destination(), panel.id());
        session.started = now();
        return Status.BUSY;
    }

    private static Status commit(Session session, Intent intent, DoorSite other, DoorEndpoint partner) {
        var player = session.player;
        var panel = session.panel;
        var ledger = DoorLedger.get(player.getServerForPlayer());
        var registry = PortalRegistry.get(player.worldObj);
        if (partner != null && ledger.find(partner.id()) != partner) return Status.CHANGED;
        UUID id = panel.id() == null ? partner == null ? UUID.randomUUID() : partner.id() : panel.id();
        var settings = panel.effective(intent.destination(), intent.settings());
        boolean personal = session.original != null && session.original.personal()
            || partner != null && partner.personal();
        var door = new DoorEndpoint(id, player.getUniqueID(), panel.site(), other, settings, panel.reverse(), personal);
        var result = DoorAccess.check(player, door, partner == null ? panel.id() : partner.id());
        if (result != Status.OK) return result;
        if (!session.valid() || partner != null && ledger.find(partner.id()) != partner) return Status.CHANGED;
        if (other == null) {
            if (registry.find(id) != null) return Status.CHANGED;
            ledger.add(door);
            DoorEffect.emit(door, Phase.WAIT);
        } else if (!publish(player, ledger, registry, session.group, session.original, door, partner)) {
            return Status.CHANGED;
        }
        DoorTool.save(session.stack, intent.settings(), panel.tuning() || other == null ? id : null, panel.site());
        changed(player);
        return other == null ? Status.WAITING : Status.PAIRED;
    }

    private static boolean publish(EntityPlayerMP player, DoorLedger ledger, PortalRegistry registry,
        PortalGroup previous, DoorEndpoint original, DoorEndpoint door, DoorEndpoint partner) {
        var group = door.group(previous);
        if (!ledger.publish(registry, previous, group, original, partner)) return false;
        if (partner != null && !partner.id()
            .equals(door.id())) DoorEffect.emit(partner, Phase.FADE);
        if (!group.equals(previous)) EditHistory.record(player, previous, group);
        if (original != null && original.other() != null
            && !original.other()
                .equals(door.other()))
            DoorEffect.linked(original.opposite(), Phase.CLOSE, previous);
        DoorEffect.linked(door, Phase.OPEN, group);
        DoorEffect.linked(door.opposite(), Phase.OPEN, group);
        return true;
    }

    private static boolean closePair(EntityPlayerMP player, DoorEndpoint door, PortalGroup group, boolean unlink) {
        var registry = PortalRegistry.get(player.worldObj);
        var ledger = DoorLedger.get(player.getServerForPlayer());
        if (!ledger.publish(registry, group, null)) return false;
        if (!unlink) EditHistory.record(player, group, null);
        DoorEffect.linked(door, Phase.CLOSE, group);
        DoorEffect.linked(door.opposite(), Phase.CLOSE, group);
        return true;
    }

    private static Status detach(Session session, boolean unlink) {
        var door = session.original;
        if (door == null || unlink && door.other() == null) return Status.CHANGED;
        var player = session.player;
        var ledger = DoorLedger.get(player.getServerForPlayer());
        if (!session.valid() || !door.owner()
            .equals(player.getUniqueID())) return Status.DENIED;
        if (session.group != null) {
            if (!closePair(player, door, session.group, unlink)) return Status.CHANGED;
        } else {
            ledger.remove(door);
            DoorEffect.emit(door, Phase.FADE);
        }
        if (unlink) {
            var local = new DoorEndpoint(
                door.id(),
                door.owner(),
                door.site(),
                null,
                door.settings(),
                false,
                door.personal());
            var peer = new DoorEndpoint(
                UUID.randomUUID(),
                door.owner(),
                door.other(),
                null,
                door.settings(),
                false,
                door.personal());
            ledger.add(local);
            ledger.add(peer);
            DoorEffect.emit(local, Phase.WAIT);
            DoorEffect.emit(peer, Phase.WAIT);
        }
        DoorTool.save(session.stack, door.settings(), unlink ? door.id() : null, door.site());
        changed(player);
        return unlink ? Status.UNLINKED : Status.REMOVED;
    }

    public static void changed(EntityPlayerMP player) {
        player.inventory.markDirty();
        player.inventoryContainer.detectAndSendChanges();
    }

    private static void finish(Session session, Status status) {
        session.close();
        if (status == Status.PAIRED || status == Status.WAITING
            || status == Status.UNLINKED
            || status == Status.REMOVED
            || status == Status.CHANGED) SESSIONS.remove(session.player.getUniqueID(), session);
        reply(session.player, status, session.panel.token());
    }

    public static void tick(WorldServer world, int tick) {
        DoorFlights.tick(tick);
        var ledger = DoorLedger.get(world);
        if (!ledger.waiting()
            .isEmpty()) DoorEffect.refresh(ledger, tick);
        SEARCHES.run(SESSIONS.values(), (session, deadline) -> {
            if (SESSIONS.get(session.player.getUniqueID()) != session) return;
            if (session.search == null) {
                if (tick - session.opened > 12000 || !session.valid()) {
                    SESSIONS.remove(session.player.getUniqueID(), session);
                    session.close();
                }
                return;
            }
            try {
                if (!session.valid()) finish(session, Status.CHANGED);
                else if (tick - session.started > 360) finish(session, Status.UNLOADED);
                else if (session.search.step(session.player, deadline)) {
                    var status = session.search.status();
                    if (status == Status.OK) status = commit(session, session.pending, session.search.site(), null);
                    finish(session, status);
                }
            } catch (RuntimeException | LinkageError failure) {
                ImmersivePortals.LOG.warn("Unable to prepare a dimensional exit", failure);
                finish(session, Status.WORLD);
            }
        });
        int searches = 0;
        for (var session : SESSIONS.values()) if (session.search != null) searches++;
        PortalStats.tools(
            ledger.waiting()
                .size(),
            searches,
            DoorFlights.active());
    }

    public static void logout(UUID owner) {
        var session = SESSIONS.remove(owner);
        if (session != null) session.close();
        DoorFlights.cancel(owner);
    }

    public static void reset() {
        for (var session : SESSIONS.values()) session.close();
        SESSIONS.clear();
        DoorFlights.reset();
    }
}
