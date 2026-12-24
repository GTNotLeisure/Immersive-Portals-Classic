package dev.immersiveportals.classic.frameless;

import java.util.ArrayDeque;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.item.ItemStack;
import net.minecraft.server.MinecraftServer;
import net.minecraftforge.common.DimensionManager;

import dev.immersiveportals.classic.ImmersivePortals;
import dev.immersiveportals.classic.api.PortalRegistry;
import dev.immersiveportals.classic.editor.PortalAnchor;
import dev.immersiveportals.classic.editor.WandGeometry;
import dev.immersiveportals.classic.frameless.DoorEffect.Flight;
import dev.immersiveportals.classic.frameless.DoorEffect.Phase;
import dev.immersiveportals.classic.frameless.DoorReply.Status;
import dev.immersiveportals.classic.frameless.DoorRequest.Action;
import dev.immersiveportals.classic.frameless.DoorRequest.Intent;
import dev.immersiveportals.classic.frameless.DoorTool.Kind;

public class DoorFlights {

    private static final Map<UUID, ArrayDeque<Shot>> FLIGHTS = new LinkedHashMap<>();
    private static final DoorWork<UUID> IMPACTS = new DoorWork<>();

    private static class Shot {

        private final EntityPlayerMP player;
        private final ItemStack stack;
        private final DoorAim path;
        private final DoorEndpoint proposed;
        private final DoorEndpoint replacing;
        private final boolean second;
        private final int landing;
        private final DoorCandidates candidates;

        private Shot(EntityPlayerMP player, DoorAim path, DoorEndpoint proposed, DoorEndpoint replacing, boolean second,
            int landing) {
            this.player = player;
            this.path = path;
            stack = player.getHeldItem();
            this.proposed = proposed;
            this.replacing = replacing;
            this.second = second;
            this.landing = landing;
            candidates = DoorCandidates.forShot(proposed.site());
        }

        private void release() {
            if (!second && proposed.id()
                .equals(DoorTool.selected(stack)) && DoorTool.syncLauncher(stack, null)) DoorServer.changed(player);
        }

        private boolean valid() {
            if (!player.isEntityAlive() || player.playerNetServerHandler == null
                || player.playerNetServerHandler.playerEntity != player
                || !player.playerNetServerHandler.netManager.isChannelOpen()) return false;
            var held = DoorTool.held(player);
            return held != null && held.kind() == Kind.LAUNCHER
                && player.getHeldItem() == stack
                && PortalRegistry.get(player.worldObj)
                    .canEdit(player, null);
        }

        private Status land(int tick, long deadline) {
            if (!valid()) return Status.CHANGED;
            if (tick - landing > 40 || !path.routeIntact(player)) return Status.MISSED;
            var owner = player.getUniqueID();
            var world = DimensionManager.getWorld(
                proposed.site()
                    .dimension());
            if (world == null) return Status.WORLD;
            var ledger = DoorLedger.get(world);
            var registry = PortalRegistry.get(world);
            var first = ledger.launcher(owner, registry);
            if (second && (first == null || first.other() != null
                || !first.id()
                    .equals(proposed.id()))
                || !second && !matches(first, replacing)) return Status.CHANGED;
            var settings = proposed.settings();
            var ignored = replacing == null ? null : replacing.id();
            do {
                var candidate = candidates.current();
                if (candidate == null) return Status.MISSED;
                if (candidate.valid() && world.blockExists(candidate.x(), candidate.y(), candidate.z())
                    && (!candidate.horizontal() || DoorSpace.flat(world, candidate, settings, false))) {
                    var next = new DoorEndpoint(
                        proposed.id(),
                        owner,
                        candidate,
                        second ? first.site() : null,
                        settings,
                        second);
                    var check = DoorAccess.checkSite(player, next, ignored);
                    if (check == Status.OK) {
                        var peer = DoorAccess.checkPeer(player, next, ignored);
                        if (peer != Status.OK) return peer;
                        if (!valid() || !matches(first, ledger.launcher(owner, registry)) || !path.routeIntact(player))
                            return Status.CHANGED;
                        if (second) {
                            var group = next.group(null);
                            if (!ledger.publish(registry, null, group, first)) return Status.CHANGED;
                            ledger.launched(next, registry);
                            DoorTool.syncLauncher(stack, null);
                            DoorServer.changed(player);
                            DoorEffect.emit(next, Phase.HIT_SECOND);
                            DoorEffect.emit(next.opposite(), Phase.OPEN);
                            DoorEffect.emit(next, Phase.OPEN);
                            return Status.PAIRED;
                        }
                        if (replacing != null) {
                            var current = registry.find(replacing.id());
                            if (current == null || !registry.canEdit(player, current)
                                || !ledger.publish(registry, current, null)) return Status.CHANGED;
                            ledger.clearLauncher(owner);
                        }
                        ledger.add(next);
                        DoorTool.syncLauncher(stack, next);
                        DoorServer.changed(player);
                        DoorEffect.emit(next, Phase.HIT_FIRST);
                        DoorEffect.emit(next, Phase.WAIT);
                        return Status.WAITING;
                    }
                    if (check == Status.DENIED) return Status.DENIED;
                }
                candidates.advance();
            } while (System.nanoTime() - deadline < 0);
            return Status.BUSY;
        }
    }

    private DoorFlights() {}

    private static boolean matches(DoorEndpoint a, DoorEndpoint b) {
        return Objects.equals(a, b);
    }

    /**
     * Only the firing stack can display an uncommitted first shot. A landed end belongs to the player.
     */
    public static DoorEndpoint pending(EntityPlayerMP player, ItemStack stack) {
        var owner = player.getUniqueID();
        var shots = FLIGHTS.get(owner);
        var first = shots == null ? null : shots.peekFirst();
        if (first != null && !first.second
            && player == first.player
            && stack == first.stack
            && stack == player.getHeldItem()) return first.proposed;
        return DoorLedger.get(player.getServerForPlayer())
            .pendingLauncher(owner);
    }

    public static void handle(EntityPlayerMP player, DoorTool tool, Intent request) {
        var stack = player.getHeldItem();
        if (request.action() == Action.RESIZE) {
            var size = request.settings()
                .forLauncher();
            var pending = pending(player, stack);
            boolean changed = DoorTool.syncLauncher(stack, pending);
            if (pending == null && request.destination() == 0 && !size.equals(tool.settings(stack))) {
                DoorTool.save(stack, size, null, null);
                changed = true;
            }
            if (request.destination() >= 8 && request.destination() == DoorTool.limitRange(request.destination())
                && request.destination() != DoorTool.launcherRange(stack)) {
                DoorTool.saveRange(stack, request.destination());
                changed = true;
            }
            if (changed) DoorServer.changed(player);
            return;
        }
        var owner = player.getUniqueID();
        var ledger = DoorLedger.get(player.getServerForPlayer());
        var registry = PortalRegistry.get(player.worldObj);
        var existing = ledger.launcher(owner, registry);
        if (request.action() == Action.CLEAR) {
            cancel(owner);
            if (existing != null) {
                if (existing.other() == null) {
                    ledger.remove(existing);
                    DoorEffect.emit(existing, Phase.FADE);
                } else {
                    var current = registry.find(existing.id());
                    if (current == null || !registry.canEdit(player, current)
                        || !ledger.publish(registry, current, null)) {
                        DoorServer.reply(player, Status.CHANGED, 0);
                        return;
                    }
                    DoorEffect.emit(existing, Phase.CLOSE);
                    DoorEffect.emit(existing.opposite(), Phase.CLOSE);
                }
            }
            ledger.clearLauncher(owner);
            DoorTool.syncLauncher(stack, null);
            DoorServer.changed(player);
            player.worldObj.playSoundEffect(player.posX, player.posY, player.posZ, "note.pling", .42F, .66F);
            DoorServer.reply(player, Status.REMOVED, 0);
            return;
        }
        if (request.action() != Action.FIRE || player.isSneaking()) return;
        var queue = FLIGHTS.get(owner);
        if (DoorTool.syncLauncher(stack, pending(player, stack))) DoorServer.changed(player);
        if (queue != null && queue.size() >= 2) {
            DoorServer.reply(player, Status.BUSY, 0);
            return;
        }
        var previous = queue == null ? null : queue.peekLast();
        var first = previous == null ? existing : previous.proposed;
        boolean second = previous == null ? first != null && first.other() == null : !previous.second;
        if (previous != null && previous.second) {
            DoorServer.reply(player, Status.BUSY, 0);
            return;
        }
        var size = second ? first.settings() : tool.settings(stack);
        var aim = DoorAim.shot(player, size, second ? first.site() : null, DoorTool.launcherRange(stack));
        if (aim == null) {
            DoorServer.reply(player, Status.UNLOADED, 0);
            return;
        }
        if (!DoorAccess.allowAim(player, aim) || !matches(existing, ledger.launcher(owner, registry))) {
            DoorServer.reply(player, Status.DENIED, 0);
            return;
        }
        var eye = PortalAnchor.eye(player);
        var origin = eye.addScaled(WandGeometry.look(player), .60)
            .add(0, -.25, 0);
        var segs = aim.segments();
        double totalLen = 0;
        for (var seg : segs) totalLen += seg.start()
            .distanceTo(seg.end());
        if (totalLen < 0.1) totalLen = eye.distanceTo(aim.impact());
        int duration = Math.max(Math.max(2, segs.size()), Math.min(80, (int) Math.ceil(totalLen / 2.4)));
        int tick = MinecraftServer.getServer()
            .getTickCounter();
        var proposed = new DoorEndpoint(
            second ? first.id() : UUID.randomUUID(),
            owner,
            aim.site(),
            second ? first.site() : null,
            size,
            second);
        var replacing = second ? null : existing;
        var shot = new Shot(player, aim, proposed, replacing, second, tick + duration);
        FLIGHTS.computeIfAbsent(owner, key -> new ArrayDeque<>())
            .add(shot);
        if (!second && DoorTool.syncLauncher(stack, proposed)) DoorServer.changed(player);
        if (replacing != null) {
            DoorEffect.emit(replacing, Phase.CLOSE);
            DoorEffect.emit(replacing.opposite(), Phase.CLOSE);
        }
        player.worldObj.playSoundEffect(origin.x(), origin.y(), origin.z(), "note.pling", .45F, second ? 1.65F : 1.32F);
        /**
         * Each segment emits its own flight in the corresponding world.
         */
        if (segs.size() > 1) {
            int delay = 0;
            double traveled = 0;
            for (int i = 0; i < segs.size(); i++) {
                var seg = segs.get(i);
                var segStart = i == 0 ? origin : seg.start();
                traveled += seg.start()
                    .distanceTo(seg.end());
                boolean terminal = i == segs.size() - 1;
                int until = terminal ? duration
                    : Math.max(
                        delay + 1,
                        Math.min(duration - (segs.size() - i - 1), (int) Math.round(traveled / totalLen * duration)));
                var segSite = i == segs.size() - 1 ? aim.site()
                    : new DoorSite(
                        seg.dimension(),
                        (int) Math.floor(
                            seg.end()
                                .x()),
                        (int) Math.floor(
                            seg.end()
                                .y()),
                        (int) Math.floor(
                            seg.end()
                                .z()),
                        aim.site()
                            .face(),
                        aim.site()
                            .up(),
                        aim.site()
                            .mounted());
                var segDoor = new DoorEndpoint(proposed.id(), owner, segSite, proposed.other(), size, second);
                DoorEffect.emit(
                    segDoor,
                    second ? Phase.SECOND : Phase.FIRST,
                    new Flight(
                        i == 0 ? player.getEntityId() : -1,
                        segStart,
                        seg.end(),
                        until - delay,
                        delay,
                        terminal));
                delay = until;
            }
        } else {
            DoorEffect.emit(
                proposed,
                second ? Phase.SECOND : Phase.FIRST,
                new Flight(player.getEntityId(), origin, aim.impact(), duration));
        }
        DoorServer.reply(player, Status.FIRED, 0);
    }

    public static void tick(int tick) {
        if (FLIGHTS.isEmpty()) return;
        IMPACTS.run(FLIGHTS.keySet(), (owner, deadline) -> {
            var shots = FLIGHTS.get(owner);
            if (shots == null || shots.isEmpty()) return;
            var shot = shots.getFirst();
            if (tick - shot.landing < 0) return;
            Status result;
            try {
                result = shot.land(tick, deadline);
            } catch (RuntimeException | LinkageError failure) {
                ImmersivePortals.LOG.warn("Unable to resolve portal projectile", failure);
                result = Status.MISSED;
            }
            if (result == Status.BUSY || FLIGHTS.get(owner) != shots || shots.peek() != shot) return;
            shots.removeFirst();
            if (result != Status.WAITING && result != Status.PAIRED) {
                shot.release();
                DoorEffect.emit(shot.proposed, shot.second ? Phase.MISS_SECOND : Phase.MISS_FIRST);
                if (shot.replacing != null && shot.player.worldObj != null
                    && PortalRegistry.get(shot.player.worldObj)
                        .find(shot.replacing.id()) != null) {
                    DoorEffect.emit(shot.replacing, Phase.OPEN);
                    DoorEffect.emit(shot.replacing.opposite(), Phase.OPEN);
                }
                cancel(owner);
            }
            if (shots.isEmpty()) FLIGHTS.remove(owner, shots);
            DoorServer.reply(shot.player, result, 0);
        });
    }

    public static int active() {
        int total = 0;
        for (var shots : FLIGHTS.values()) total += shots.size();
        return total;
    }

    public static void cancel(UUID owner) {
        var queue = FLIGHTS.remove(owner);
        if (queue != null) for (var shot : queue) {
            shot.release();
            DoorEffect.emit(shot.proposed, Phase.CANCEL);
        }
    }

    public static void reset() {
        FLIGHTS.clear();
    }
}
