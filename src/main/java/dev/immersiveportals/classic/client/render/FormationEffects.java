package dev.immersiveportals.classic.client.render;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import net.minecraft.client.Minecraft;
import net.minecraft.entity.player.EntityPlayer;

import org.lwjgl.opengl.GL11;

import dev.immersiveportals.classic.api.PortalFace;
import dev.immersiveportals.classic.client.ClientPortals;
import dev.immersiveportals.classic.client.DoorControls;
import dev.immersiveportals.classic.core.geom.FramelessShape;
import dev.immersiveportals.classic.core.math.Frame3D;
import dev.immersiveportals.classic.core.math.Vec3D;
import dev.immersiveportals.classic.core.portal.GroupRole;
import dev.immersiveportals.classic.core.portal.PortalGroupLayout;
import dev.immersiveportals.classic.core.portal.PortalSnapshot;
import dev.immersiveportals.classic.editor.PortalAnchor;
import dev.immersiveportals.classic.editor.WandGeometry;
import dev.immersiveportals.classic.frameless.DoorAim;
import dev.immersiveportals.classic.frameless.DoorEffect.Event;
import dev.immersiveportals.classic.frameless.DoorEffect.Phase;
import dev.immersiveportals.classic.frameless.DoorEndpoint;
import dev.immersiveportals.classic.frameless.DoorFootprint;
import dev.immersiveportals.classic.frameless.DoorSettings;
import dev.immersiveportals.classic.frameless.DoorSite;

public class FormationEffects {

    private static final Map<Key, Opening> DOORS = new LinkedHashMap<>();
    private static final List<ShotEffect> ORBS = new ArrayList<>();
    private static double time;
    private static double animationSeconds;
    private static long lastFrame;
    private static Opening request;

    private record Key(UUID id, int dimension, Vec3D base) {

        private Key(UUID id, DoorSite site) {
            this(id, site.dimension(), site.base());
        }
    }

    private static class Opening {

        private final Event event;
        private final Frame3D frame;
        private final FramelessShape door;
        private final DoorFootprint waiting;
        private final double start;
        private final double born;
        private final UUID back;
        private final UUID reverse;
        private final UUID reverseBack;
        private int checkedAt = Integer.MIN_VALUE;
        private Vortex.State current;
        private final double initial;
        private final boolean disconnecting;
        private final double initialSize;
        private double refreshed;
        private double ready = -1;
        private double revealAt = -1;
        private double hole;
        private boolean retired;
        private boolean reserved;

        private void reserve(boolean active) {
            if (waiting == null || reserved == active) return;
            reserved = active;
            DoorControls.waitingChanged(event.site(), waiting);
        }

        private Opening(Event event, Opening previous) {
            this.event = event;
            frame = event.site()
                .frame(event.settings(), event.centered());
            door = event.site()
                .shape(event.settings(), event.centered(), false);
            waiting = event.phase() == Phase.WAIT ? new DoorFootprint(event.site(), event.settings(), event.centered())
                : null;
            double begin = time;
            for (var orb : ORBS) begin = Math.max(begin, orb.takeover(event));
            start = begin;
            refreshed = begin;
            disconnecting = previous != null && previous.event.phase() == Phase.CLOSE && event.phase() == Phase.WAIT;
            boolean retained = previous != null
                && (previous.event.phase() == Phase.WAIT || previous.event.phase() == Phase.FADE
                    || previous.event.phase() == Phase.CLOSE);
            born = retained ? Math.min(begin, previous.born) : begin;
            initialSize = previous != null && previous.current != null ? previous.current.size() : 1;
            boolean linked = event.phase() == Phase.OPEN || event.phase() == Phase.CLOSE;
            back = linked ? PortalGroupLayout.memberId(event.id(), GroupRole.BACKFACE) : null;
            reverse = linked ? PortalGroupLayout.memberId(event.id(), GroupRole.REVERSE) : null;
            reverseBack = linked ? PortalGroupLayout.memberId(event.id(), GroupRole.REVERSE_BACKFACE) : null;
            if (event.phase() == Phase.CLOSE || disconnecting) hole = 1;
            initial = previous == null ? PortalNoise.cell(
                event.id()
                    .hashCode(),
                17,
                91) * Math.PI * 2
                : previous.current == null ? previous.initial
                    : previous.current.spin() + Math.max(0, begin - time) * 2.2;
        }

        private boolean matches(PortalSnapshot portal) {
            UUID member = portal.id();
            return (member.equals(event.id()) || member.equals(back)
                || member.equals(reverse)
                || member.equals(reverseBack))
                && portal.frame()
                    .origin()
                    .distanceSquaredTo(frame.origin()) < .000001
                && portal.dimension()
                    .equals(
                        Integer.toString(
                            event.site()
                                .dimension()));
        }

        private boolean available(Minecraft client) {
            if (client.thePlayer == null || checkedAt == client.thePlayer.ticksExisted) return false;
            checkedAt = client.thePlayer.ticksExisted;
            var face = ClientPortals.face(event.id(), GroupRole.PRIMARY);
            if (face == null || !matches(face.portal())) face = ClientPortals.face(event.id(), GroupRole.REVERSE);
            if (face == null || !matches(face.portal())) return false;
            var portal = face.portal();
            var center = portal.exitOrigin();
            int dim = Integer.parseInt(portal.targetDimension());
            int cx = (int) Math.floor(center.x()) >> 4, cz = (int) Math.floor(center.z()) >> 4;
            for (int x = cx - 1; x <= cx + 1; x++) {
                for (int z = cz - 1; z <= cz + 1; z++) {
                    if (dim == client.thePlayer.dimension && client.theWorld.getChunkProvider()
                        .chunkExists(x, z)
                        && !client.theWorld.getChunkFromChunkCoords(x, z)
                            .isEmpty())
                        continue;
                    if (!ClientPortals.terrain()
                        .hasColumn(dim, x, z)) return false;
                }
            }
            return true;
        }

        private Vortex.State state(Minecraft client) {
            if (time < start) return null;
            double elapsed = time - start;
            double size = 1 - Math.pow(1 - Math.max(0, Math.min(1, (time - born) / .45)), 3);
            double spin = initial + 2.2 * elapsed;
            double intensity = 1, red = 0;
            switch (event.phase()) {
                case OPEN -> {
                    boolean quick = door.range() == FramelessShape.LONG_RANGE;
                    if (ready < 0 && available(client)) ready = time;
                    if (revealAt < 0 && (elapsed >= 4
                        || elapsed >= (quick ? .45 : 1) && ready >= 0 && time - ready >= (quick ? .10 : .40)))
                        revealAt = time;
                    if (revealAt >= 0) {
                        double run = time - revealAt;
                        double charge = Math.min(1, run / .35);
                        double open = Math.max(0, Math.min(1, (run - .35) / 1.2));
                        spin += 6.6 * (Math.max(0, run - .35) + .175 * charge * charge);
                        intensity = 1 + .82 * charge * (1 - open);
                        hole = 1 - Math.pow(1 - open, 2.5);
                        retired = open >= 1;
                    }
                }
                case WAIT -> {
                    if (disconnecting) {
                        double collapse = Math.max(0, Math.min(1, elapsed - .10));
                        hole = 1 - collapse * collapse;
                        spin += collapse * collapse * 3.3;
                        intensity = 1 + .48 * Math.sin(collapse * Math.PI);
                    }
                    double fade = this == request ? 0 : time - refreshed - 5;
                    if (fade > 0) {
                        size *= 1 - PortalNoise.smooth(fade / .6);
                        retired = fade >= .6;
                    }
                }
                case CLOSE -> {
                    double collapse = Math.max(0, Math.min(1, elapsed - .10));
                    size = 1 - PortalNoise.smooth((elapsed - 1.10) / .22);
                    hole = 1 - collapse * collapse;
                    intensity = 1 + collapse * .48;
                    spin += elapsed * elapsed * 3.3;
                    retired = elapsed >= 1.32;
                }
                case FADE, FAILURE -> {
                    double duration = event.phase() == Phase.FAILURE ? .7 : .6;
                    double fade = Math.min(elapsed / duration, 1);
                    size = initialSize * (1 - fade * fade);
                    if (event.phase() == Phase.FAILURE) red = .78 * Math.sin(fade * Math.PI);
                    spin += fade * fade * 4;
                    retired = elapsed >= duration;
                }
                default -> retired = true;
            }
            return new Vortex.State(size, hole, spin, intensity, red, animationSeconds);
        }
    }

    private FormationEffects() {}

    public static double time() {
        return time;
    }

    public static void frame(Minecraft client, float partialTicks) {
        long now = System.nanoTime();
        if (lastFrame != 0 && !client.isGamePaused()) time += Math.max(0, (now - lastFrame) * 1e-9);
        lastFrame = now;
        if (client.renderViewEntity != null)
            animationSeconds = (client.renderViewEntity.ticksExisted + (double) partialTicks) * .05;
        if (request != null && time - request.start > 45) request = null;
        if (client.thePlayer == null) return;
        ORBS.removeIf(orb -> orb.expired(time));
        for (Iterator<Opening> it = DOORS.values()
            .iterator(); it.hasNext();) {
            var opening = it.next();
            int dim = opening.event.site()
                .dimension();
            if (dim != client.thePlayer.dimension && ClientPortals.terrain()
                .blocks(dim) == null) {
                opening.reserve(false);
                it.remove();
                continue;
            }
            opening.current = opening.state(client);
            opening.reserve(!opening.retired && time - opening.refreshed <= 5);
            if (opening.retired) it.remove();
        }
    }

    public static void request(Event event) {
        request = new Opening(event, null);
    }

    public static void complete(boolean success) {
        if (request != null && !success) {
            var old = request.event;
            receive(new Event(Phase.FAILURE, old.id(), old.site(), old.settings(), old.centered(), null));
        }
        request = null;
    }

    public static boolean visible() {
        return request != null || !DOORS.isEmpty() || !ORBS.isEmpty();
    }

    public static boolean hidesPreview(DoorSite site) {
        return hidesPreview(site, null);
    }

    public static boolean hidesPreview(DoorSite site, UUID editing) {
        if (request != null) return true;
        if (site == null) return false;
        for (var door : DOORS.values()) {
            if (!door.event.site()
                .equals(site)) continue;
            if (door.waiting == null || !door.event.id()
                .equals(editing) || time - door.start < (door.disconnecting ? 1.1 : .45)) return true;
        }
        return false;
    }

    public static boolean overlapsWaiting(DoorSite site, DoorSettings settings, boolean centered, UUID editing,
        UUID partner) {
        DoorFootprint footprint = null;
        for (var door : DOORS.values()) {
            var event = door.event;
            if (!door.reserved || event.id()
                .equals(editing)
                || event.id()
                    .equals(partner)
                || site.dimension() != event.site()
                    .dimension()
                || Math.abs(
                    site.x() - event.site()
                        .x())
                    > 18
                || Math.abs(
                    site.z() - event.site()
                        .z())
                    > 18
                || Math.abs(
                    site.y() - event.site()
                        .y())
                    > 18)
                continue;
            if (footprint == null) footprint = new DoorFootprint(site, settings, centered);
            if (footprint.overlaps(door.waiting)) return true;
        }
        return false;
    }

    public static void receive(Event event) {
        var client = Minecraft.getMinecraft();
        int dim = event.site()
            .dimension();
        if (client.thePlayer == null || (client.thePlayer.dimension != dim && ClientPortals.terrain()
            .blocks(dim) == null)) return;
        var key = new Key(event.id(), event.site());
        if (event.phase() == Phase.CANCEL) {
            ORBS.removeIf(orb -> orb.pending(event.id()));
            return;
        }
        if (event.phase() == Phase.HIT_FIRST || event.phase() == Phase.HIT_SECOND
            || event.phase() == Phase.MISS_FIRST
            || event.phase() == Phase.MISS_SECOND) {
            for (var orb : ORBS) if (orb.resolve(event, time)) break;
            return;
        }
        if (event.flight() != null) {
            if (ORBS.size() >= 64) ORBS.remove(0);
            var shot = event.flight();
            Vec3D from = shot.start();
            if (client.thePlayer.getEntityId() == shot.entity() && client.gameSettings.thirdPersonView == 0) {
                var player = client.thePlayer;
                var forward = WandGeometry.look(player);
                double yaw = Math.toRadians(player.rotationYaw);
                var right = new Vec3D(-Math.cos(yaw), 0, -Math.sin(yaw));
                var down = forward.cross(right);
                from = PortalAnchor.eye(player)
                    .addScaled(forward, .55)
                    .addScaled(right, .30)
                    .addScaled(down, .22);
            }
            ORBS.add(new ShotEffect(event, from, time));
            return;
        }
        var previous = DOORS.get(key);
        if (previous != null && previous.event.phase() == Phase.CLOSE && event.phase() == Phase.CLOSE) return;
        if (previous != null && event.phase() == Phase.WAIT && previous.event.equals(event)) {
            previous.refreshed = time;
            previous.reserve(true);
            return;
        }
        if (previous != null) previous.reserve(false);
        // Unlinking creates a new peer ID. Transfer the old face at that site instead of drawing two vortices.
        if (previous == null && (event.phase() == Phase.WAIT || event.phase() == Phase.OPEN)) {
            for (var iterator = DOORS.values()
                .iterator(); iterator.hasNext();) {
                var old = iterator.next();
                if (old.event.site()
                    .equals(event.site()) && (old.event.phase() == Phase.CLOSE || old.event.phase() == Phase.FADE)) {
                    previous = old;
                    iterator.remove();
                    break;
                }
            }
        }
        if (request != null && request.event.site()
            .equals(event.site())
            && (event.phase() == Phase.WAIT || event.phase() == Phase.OPEN || event.phase() == Phase.FAILURE)) {
            previous = request;
            request = null;
        }
        if (DOORS.size() >= 128 && !DOORS.containsKey(key)) {
            var oldest = DOORS.values()
                .iterator();
            oldest.next()
                .reserve(false);
            oldest.remove();
        }
        var opening = new Opening(event, previous);
        opening.current = opening.state(client);
        DOORS.put(key, opening);
        opening.reserve(true);
    }

    public static DoorEndpoint waiting(EntityPlayer player, UUID id, DoorSite site) {
        if (site == null || site.dimension() != player.dimension) return null;
        var opening = DOORS.get(new Key(id, site));
        if (opening == null || opening.waiting == null || opening.retired || !opening.event.owned()) return null;
        return new DoorEndpoint(id, player.getUniqueID(), site, null, opening.event.settings(), false);
    }

    public static boolean aimedWaiting(EntityPlayer player, PortalFace hit) {
        if (DOORS.isEmpty()) return false;
        var aim = DoorAim.tuning(player, hit);
        for (var opening : DOORS.values()) {
            var event = opening.event;
            if (event.phase() == Phase.WAIT && event.owned()
                && !opening.retired
                && time >= opening.start
                && event.site()
                    .dimension() == player.dimension
                && opening.door.range() != FramelessShape.LONG_RANGE
                && Double.isFinite(aim.distance(opening.frame, opening.door))) return true;
        }
        return false;
    }

    public static double reveal(PortalSnapshot portal, double distance, double normalizedRadius) {
        if (DOORS.isEmpty() || distance < .50 && normalizedRadius < 1) return 1;
        for (var door : DOORS.values()) {
            if ((door.event.phase() == Phase.OPEN || door.event.phase() == Phase.CLOSE) && door.matches(portal))
                return door.hole;
        }
        return 1;
    }

    public static void draw(Minecraft client, float partialTicks, Vec3D eye) {
        draw(client, partialTicks, eye, client.thePlayer != null ? client.thePlayer.dimension : 0, false);
    }

    public static void draw(Minecraft client, float partialTicks, Vec3D eye, boolean inPortalView) {
        draw(client, partialTicks, eye, client.thePlayer != null ? client.thePlayer.dimension : 0, inPortalView);
    }

    public static void draw(Minecraft client, float partialTicks, Vec3D eye, int dimension, boolean inPortalView) {
        if (request == null && DOORS.isEmpty() && ORBS.isEmpty()) return;
        try (var guide = inPortalView ? new WorldGuide(eye) : new WorldGuide(client.renderViewEntity, partialTicks)) {
            GL11.glDisable(GL11.GL_FOG);
            if (request != null && request.event.site()
                .dimension() == dimension) draw(client, guide, eye, request);
            for (var opening : DOORS.values()) {
                if (opening.event.site()
                    .dimension() == dimension) draw(client, guide, eye, opening);
            }
            ORBS.removeIf(orb -> {
                if (orb.dimension() == dimension) return !orb.draw(client, guide, eye, time);
                return orb.dimension() != client.thePlayer.dimension && ClientPortals.terrain()
                    .blocks(orb.dimension()) == null;
            });
        }
    }

    private static void draw(Minecraft client, WorldGuide guide, Vec3D eye, Opening opening) {
        if (opening == request) opening.current = opening.state(client);
        var state = opening.current;
        if (state == null || opening.retired
            || opening.frame.origin()
                .distanceSquaredTo(eye) > 128 * 128)
            return;
        if ((opening.event.phase() == Phase.OPEN || opening.event.phase() == Phase.CLOSE || opening.disconnecting)
            && Math.abs(opening.frame.signedDistance(eye)) < .50) return;
        Vortex.opening(guide, opening.frame, opening.door, eye, state);
    }

    public static void clear() {
        DOORS.clear();
        ORBS.clear();
        request = null;
        lastFrame = 0;
        time = 0;
    }
}
