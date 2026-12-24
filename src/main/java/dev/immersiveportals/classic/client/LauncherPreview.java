package dev.immersiveportals.classic.client;

import java.lang.ref.WeakReference;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.world.World;

import dev.immersiveportals.classic.api.PortalFace;
import dev.immersiveportals.classic.client.render.DoorPreview.Target;
import dev.immersiveportals.classic.client.render.FormationEffects;
import dev.immersiveportals.classic.core.math.Vec3D;
import dev.immersiveportals.classic.editor.PlacementSpace;
import dev.immersiveportals.classic.frameless.DoorAim;
import dev.immersiveportals.classic.frameless.DoorCandidates;
import dev.immersiveportals.classic.frameless.DoorPlacement;
import dev.immersiveportals.classic.frameless.DoorReply.Status;
import dev.immersiveportals.classic.frameless.DoorSettings;
import dev.immersiveportals.classic.frameless.DoorSite;
import dev.immersiveportals.classic.frameless.DoorSpace;
import dev.immersiveportals.classic.frameless.DoorTool;
import dev.immersiveportals.classic.portal.PortalRay;

public class LauncherPreview {

    private static final long BUDGET = 300_000L;
    private static final int LIMIT = 128;
    protected static final int SEARCH_RADIUS = 32;
    private static final PlacementSpace CLEAR = new PlacementSpace(List.of(), false, false);

    private record Aim(World world, int dimension, int tick, Vec3D eye, Vec3D look, DoorSettings settings, int range,
        int grid, DoorPlacement placement, float yaw) {}

    private Aim lastAim;
    private DoorAim shot;
    private WeakReference<World> sampled;
    private Target contact;
    private Target landing;
    private DoorSite first;
    private UUID partner;
    private DoorCandidates candidates;
    private int lastTick;
    private int searchTick = Integer.MIN_VALUE;
    private WeakReference<World> searchWorld;

    public void clear() {
        lastAim = null;
        shot = null;
        clearLanding();
    }

    private void clearLanding() {
        sampled = null;
        contact = landing = null;
        first = null;
        partner = null;
        candidates = null;
    }

    public DoorAim aim(EntityPlayer player, DoorSettings settings, DoorSite first, int range) {
        var aim = new Aim(
            player.worldObj,
            player.dimension,
            player.ticksExisted,
            PortalRay.eye(player),
            PortalRay.point(player.getLook(1)),
            settings,
            range,
            DoorTool.grid(player.getHeldItem()),
            DoorTool.floating(player.getHeldItem()),
            player.rotationYaw);
        if (!aim.equals(lastAim)) {
            shot = DoorAim.shot(player, settings, first, range);
            lastAim = aim;
        }
        return shot;
    }

    public boolean shifted() {
        return landing != null && !landing.site()
            .equals(contact.site());
    }

    public boolean searching() {
        return candidates != null && !shifted();
    }

    public Target resolve(World world, int tick, Target hit, DoorSite first, UUID partner) {
        if (world == null || hit == null) {
            clearLanding();
            return null;
        }
        boolean same = sampled != null && sampled.get() == world
            && tick >= lastTick
            && hit.equals(contact)
            && Objects.equals(this.first, first)
            && Objects.equals(this.partner, partner);
        if (same && (tick == lastTick || candidates == null && tick - lastTick < 10)) return landing;
        long start = System.nanoTime();
        lastTick = tick;
        List<PortalFace> nearby = null;
        if (!same || candidates == null) {
            var previous = same && shifted() ? landing : null;
            if (!same) sampled = new WeakReference<>(world);
            contact = hit;
            this.first = first;
            this.partner = partner;
            candidates = null;
            landing = original();
            if (hit.site()
                .floating()
                || landing.space()
                    .unknown()
                || landing.space()
                    .clear() && !landing.blocked())
                return landing;
            candidates = DoorCandidates.forShot(hit.site());
            candidates.advance();
            if (previous != null) {
                nearby = nearby();
                if (check(world, previous.site(), nearby) == Status.OK) landing = previous;
            }
        }
        /*
         * Clicks in one scene share a budget. A new scene may reuse the tick number.
         */
        if (searchTick == tick && searchWorld != null && searchWorld.get() == world) return landing;
        searchTick = tick;
        searchWorld = sampled;
        if (nearby == null) nearby = nearby();
        for (int i = 0; i < LIMIT; i++) {
            var site = candidates.current();
            if (site == null) {
                candidates = null;
                landing = original();
                break;
            }
            var result = check(world, site, nearby);
            if (result == Status.OK || result == Status.UNLOADED) {
                candidates = null;
                if (result == Status.OK) landing = new Target(site, hit.settings(), hit.centered(), CLEAR, false);
                else {
                    /*
                     * A missing section may contain a closer valid site.
                     */
                    var space = hit.space();
                    landing = new Target(
                        hit.site(),
                        hit.settings(),
                        hit.centered(),
                        new PlacementSpace(space.obstructions(), true, space.overlap()),
                        hit.blocked());
                }
                break;
            }
            candidates.advance();
            if (System.nanoTime() - start >= BUDGET) break;
        }
        return landing;
    }

    private Target original() {
        var space = contact.space();
        if (space.unknown() || space.overlap() || !overlaps(contact.site())) return contact;
        return new Target(
            contact.site(),
            contact.settings(),
            contact.centered(),
            new PlacementSpace(space.obstructions(), false, true),
            contact.blocked());
    }

    private List<PortalFace> nearby() {
        var site = contact.site();
        /*
         * Include the server's 16-block search around every candidate in one spatial lookup.
         */
        return ClientPortals.nearby(
            site.dimension(),
            site.frame(contact.settings(), contact.centered())
                .origin(),
            SEARCH_RADIUS);
    }

    private boolean overlaps(DoorSite site) {
        return first != null && DoorSpace.overlaps(site, first, contact.settings());
    }

    private Status check(World world, DoorSite site, List<PortalFace> nearby) {
        var settings = contact.settings();
        var result = DoorSpace.landing(world, site, settings, contact.centered(), nearby);
        if (result != Status.OK) return result;
        return overlaps(site) || FormationEffects.overlapsWaiting(site, settings, contact.centered(), null, partner)
            ? Status.OVERLAP
            : Status.OK;
    }
}
