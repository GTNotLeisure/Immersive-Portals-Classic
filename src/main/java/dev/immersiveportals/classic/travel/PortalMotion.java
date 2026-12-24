package dev.immersiveportals.classic.travel;

import net.minecraft.client.entity.EntityPlayerSP;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityLiving;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.projectile.EntityFireball;
import net.minecraft.potion.Potion;

import cpw.mods.fml.relauncher.Side;
import cpw.mods.fml.relauncher.SideOnly;
import dev.immersiveportals.classic.config.PortalConfig;
import dev.immersiveportals.classic.core.geom.FramelessShape;
import dev.immersiveportals.classic.core.geom.RectShape;
import dev.immersiveportals.classic.core.math.Box3D;
import dev.immersiveportals.classic.core.math.LookAngles;
import dev.immersiveportals.classic.core.math.Plane3D;
import dev.immersiveportals.classic.core.math.Quat;
import dev.immersiveportals.classic.core.math.Vec3D;
import dev.immersiveportals.classic.core.portal.PortalFlags;
import dev.immersiveportals.classic.core.portal.PortalSnapshot;
import dev.immersiveportals.classic.core.portal.Traversal;

public record PortalMotion(Vec3D position, Vec3D velocity, float yaw, float pitch, float fallDistance, Quat gravity,
    float roll, boolean boundary, int stoppedAxes, int gravityAge) {

    public PortalMotion {
        if (gravityAge < 0 || gravityAge >= GravityTransition.DURATION)
            throw new IllegalArgumentException("Invalid portal gravity age");
    }

    public PortalMotion(Vec3D position, Vec3D velocity, float yaw, float pitch, float fallDistance, Quat gravity,
        float roll, boolean boundary, int stoppedAxes) {
        this(position, velocity, yaw, pitch, fallDistance, gravity, roll, boundary, stoppedAxes, 0);
    }

    public PortalMotion(Vec3D position, Vec3D velocity, float yaw, float pitch, float fallDistance, Quat gravity,
        float roll, boolean boundary) {
        this(position, velocity, yaw, pitch, fallDistance, gravity, roll, boundary, 0);
    }

    public PortalMotion(Vec3D position, Vec3D velocity, float yaw, float pitch, float fallDistance, Quat gravity,
        float roll) {
        this(position, velocity, yaw, pitch, fallDistance, gravity, roll, false);
    }

    // Vanilla multiplayer rejects a movement packet or server motion exceeding ten blocks in one tick.
    public static final double MAX_PLAYER_SPEED = 9.0;

    public interface VanillaPortalState {

        public boolean ipclassic$beginMotion(int round);

        public boolean ipclassic$copyDetached(Entity source);

        public void ipclassic$clearVanillaPortal();
    }

    public static PortalMotion through(Entity entity, PortalSnapshot portal, PortalContact contact, Vec3D motion) {
        return through(entity, portal, contact, motion, false);
    }

    public static PortalMotion through(Entity entity, PortalSnapshot portal, PortalContact contact, Vec3D motion,
        boolean sharedWall) {
        return through(entity, portal, contact, motion, sharedWall, null);
    }

    /**
     * Seats and leads use the group's placement and clearance sweep.
     */
    public static PortalMotion follow(Entity entity, PortalSnapshot portal, Vec3D eye, Vec3D motion, Vec3D position) {
        return through(entity, portal, new PortalContact(1, eye, false), motion, false, position);
    }

    private static PortalMotion through(Entity entity, PortalSnapshot portal, PortalContact contact, Vec3D motion,
        boolean sharedWall, Vec3D groupPosition) {
        // Preserve full falling momentum for portal flinging when a floor portal's backing
        // zeroed Y velocity on the landing tick before the crossing pass ran.
        float falling = PortalFalls.distance(entity);
        if (entity instanceof EntityLivingBase && falling > 0.75F
            && (contact.boundary() || entity.isCollidedVertically || entity.onGround)) {
            var normal = portal.normalAt(contact.hit());
            if (PortalContact.horizontal(normal) && normal.y() > 0) {
                double fallSpeed = Math.min(3.5, Math.sqrt(2.0 * 0.08 * falling) * 0.94);
                if (motion.y() > -fallSpeed) motion = motion.with(1, -fallSpeed);
            }
        }
        Traversal.Carried carried = Traversal
            .carry(portal, contact.anchor(), motion, entity.rotationYaw, entity.rotationPitch, contact.hit());
        Vec3D position = groupPosition != null ? groupPosition
            : exitPosition(entity, portal, carried.position(), contact, sharedWall);
        Vec3D velocity = portal.hasFlag(PortalFlags.SCALES_ENTITIES) ? carried.velocity()
            : limit(
                portal.warp()
                    .applyDirection(motion),
                Traversal.MAX_SPEED);
        if (entity instanceof EntityPlayer) {
            velocity = limit(velocity, MAX_PLAYER_SPEED);
        }
        Quat gravity = Quat.IDENTITY;
        int gravityAge = 0;
        float roll = 0;
        if (PortalConfig.rotateGravity) {
            boolean rotate = portal.hasFlag(PortalFlags.ROTATES_GRAVITY);
            if (rotate && !portal.warp()
                .applyDirection(Vec3D.UNIT_Y)
                .approxEquals(Vec3D.UNIT_Y, 1e-9)) {
                // A new tilt composes with the current physical up, including a same-tick inverse crossing.
                gravity = Quat.between(
                    Vec3D.UNIT_Y,
                    portal.warp()
                        .applyDirection(GravityTransition.up(entity)));
            } else {
                var previous = GravityTransition.progress(entity);
                if (previous != null) {
                    // A level turn rotates the entire interpolation path without extending its lifetime.
                    var up = previous.initialUp();
                    gravity = Quat.between(
                        Vec3D.UNIT_Y,
                        rotate ? portal.warp()
                            .applyDirection(up) : up);
                    gravityAge = previous.elapsed();
                }
            }
        }
        if (PortalConfig.rotateGravity && entity instanceof EntityPlayer) {
            Vec3D viewUp = LookAngles.direction(entity.rotationYaw, entity.rotationPitch - 90);
            double previousRoll = Math.toRadians(GravityTransition.cameraRoll(entity, 0));
            if (previousRoll != 0) {
                // A second crossing can happen before the first camera roll has settled.
                Vec3D viewRight = LookAngles.direction(entity.rotationYaw + 90, 0);
                viewUp = viewUp.mul(Math.cos(previousRoll))
                    .addScaled(viewRight, Math.sin(previousRoll));
            }
            Vec3D exitViewUp = portal.warp()
                .applyDirection(viewUp);
            Vec3D up = LookAngles.direction(carried.yaw(), carried.pitch() - 90);
            Vec3D right = LookAngles.direction(carried.yaw() + 90, 0);
            float computed = (float) Math.toDegrees(Math.atan2(exitViewUp.dot(right), exitViewUp.dot(up)));
            if (Math.abs(computed) >= 0.25F) {
                roll = computed;
            }
        }
        // Keep accumulated fall damage only for the component that still points downwards.
        float fallDistance = 0;
        if (falling > 0 && velocity.y() < 0) {
            double down = portal.warp()
                .applyDirection(Vec3D.UNIT_Y)
                .y();
            fallDistance = (float) (falling * Math.max(0, Math.min(1, down)));
        }
        float yaw = (float) carried.yaw();
        float pitch = (float) carried.pitch();
        if (velocity.lengthSquared() > 1.0e-12) {
            // Projectile renderers use different forward axes from living entities.
            if (PortalProjectiles.flight(entity) && !(entity instanceof EntityFireball)) {
                yaw = (float) -LookAngles.yawOf(velocity, -yaw);
                pitch = (float) -LookAngles.pitchOf(velocity);
            } else if (entity instanceof EntityFireball) {
                yaw = (float) LookAngles.wrapDegrees(LookAngles.yawOf(velocity, yaw - 180) + 180);
                pitch = (float) LookAngles.pitchOf(velocity);
            }
        }
        return new PortalMotion(
            position,
            velocity,
            yaw,
            pitch,
            fallDistance,
            gravity,
            roll,
            contact.boundary(),
            0,
            gravityAge);
    }

    public static Vec3D atExit(Entity entity, PortalSnapshot portal, PortalContact contact) {
        return atExit(entity, portal, contact, false);
    }

    public static Vec3D atExit(Entity entity, PortalSnapshot portal, PortalContact contact, boolean sharedWall) {
        return exitPosition(entity, portal, exitAnchor(portal, contact), contact, sharedWall);
    }

    public static Vec3D exitAnchor(PortalSnapshot portal, PortalContact contact) {
        return portal.warp()
            .applyPoint(contact.hit())
            .add(Traversal.exitOffset(portal, contact.hit(), contact.anchor(), Traversal.exitClearance(portal)));
    }

    public PortalMotion stopped(Vec3D point, int axes) {
        if (axes == 0 && stoppedAxes == 0 && point.equals(position)) return this;
        return new PortalMotion(
            point,
            clearAxes(velocity, axes),
            yaw,
            pitch,
            fallDistance,
            gravity,
            roll,
            boundary,
            axes,
            gravityAge);
    }

    public static Vec3D clearAxes(Vec3D motion, int axes) {
        if (axes == 0) return motion;
        return new Vec3D(
            (axes & 1) == 0 ? motion.x() : 0,
            (axes & 2) == 0 ? motion.y() : 0,
            (axes & 4) == 0 ? motion.z() : 0);
    }

    private static Vec3D exitPosition(Entity entity, PortalSnapshot portal, Vec3D anchor, PortalContact contact,
        boolean sharedWall) {
        /*
         * Native projectile impacts follow the ray from posY. A body clearance nudge can skip a nearby impact.
         */
        if (PortalProjectiles.flight(entity)) return anchor;
        boolean boundary = contact.boundary();
        double centerOffset = entity.height * 0.5 - entity.yOffset;
        double reference = boundary || sharedWall && PortalContact.horizontal(
            portal.frame()
                .normal()) ? centerOffset : PortalProjectiles.referenceHeight(entity);
        Vec3D position = anchor.add(0, -reference, 0);
        if (sharedWall && !boundary) return position;
        Vec3D outward = portal.warp()
            .applyDirection(portal.normalAt(contact.hit()))
            .negate();
        if (!portal.hasFlag(PortalFlags.CROSS_COLLISION)
            || !boundary && PortalContact.horizontal(outward)
                && !(portal.shape() instanceof FramelessShape)
                && !portal.hasFlag(PortalFlags.END_FRAME)
            || portal.shape() instanceof FramelessShape shape && !shape.exitMounted()) {
            var plane = new Plane3D(
                portal.warp()
                    .applyPoint(contact.hit()),
                outward);
            return PortalContact.clearBacking(entity, portal, position, plane);
        }

        // A tilted doorway in open space can intersect the player's body on both sides.
        // Advancing the entire box along its normal would push the feet into a level floor.
        if (PortalContact.horizontal(outward) || boundary && Math.abs(outward.y()) > 1.0e-6) {
            // Clear solid floor and ceiling exits while preserving the original overshoot.
            double extra = PortalContact.horizontal(outward) && outward.y() < 0 ? 0.05 : 0.0;
            double reach = (Math.abs(outward.x()) + Math.abs(outward.z())) * entity.width * 0.5
                + Math.abs(outward.y()) * entity.height * 0.5
                + extra;
            return position.addScaled(outward, reach - (centerOffset - reference) * outward.y());
        }
        if (!PortalContact.axialWall(outward)) {
            var plane = new Plane3D(
                portal.warp()
                    .applyPoint(contact.hit()),
                outward);
            return PortalContact.clearBacking(entity, portal, position, plane);
        }
        if (portal.shape() instanceof FramelessShape) {
            position = PortalContact.alignWall(entity, portal, position, outward);
        } else if (boundary && portal.shape() instanceof RectShape) {
            // Feet or head crossed first. Keep the whole body within a wall opening even at the edge of a floor portal.
            Box3D bounds = portal.exitBounds();
            if (bounds.sizeY() >= entity.height) {
                double feet = Math
                    .max(bounds.minY(), Math.min(bounds.maxY() - entity.height, position.y() - entity.yOffset));
                position = position.with(1, feet + entity.yOffset);
            }
        }
        return PortalContact.clearWall(entity, portal, position, outward);
    }

    public static Vec3D limit(Vec3D velocity, double maxSpeed) {
        double speedSquared = velocity.lengthSquared();
        return speedSquared > maxSpeed * maxSpeed ? velocity.mul(maxSpeed / Math.sqrt(speedSquared)) : velocity;
    }

    public void apply(Entity entity) {
        apply(entity, true);
    }

    public void apply(Entity entity, boolean beginTransition) {
        entity.setPositionAndRotation(position.x(), position.y(), position.z(), yaw, pitch);
        entity.lastTickPosX = entity.posX;
        entity.lastTickPosY = entity.posY;
        entity.lastTickPosZ = entity.posZ;
        entity.motionX = velocity.x();
        entity.motionY = velocity.y();
        entity.motionZ = velocity.z();
        entity.fallDistance = fallDistance;
        entity.onGround = false;
        entity.isCollidedHorizontally = false;
        entity.isCollidedVertically = false;
        entity.isCollided = false;
        if (entity instanceof EntityLivingBase living) {
            living.prevRotationYawHead = living.rotationYawHead = yaw;
            living.prevRenderYawOffset = living.renderYawOffset = yaw;
        }
        if (entity instanceof EntityLiving living) {
            var navigator = living.getNavigator();
            if (navigator != null) navigator.clearPathEntity();
        }
        if (entity instanceof VanillaPortalState state) state.ipclassic$clearVanillaPortal();
        if (entity.worldObj.isRemote) clearPortalOverlay(entity);
        if (beginTransition) GravityTransition.resume(entity, gravity, roll, gravityAge);
    }

    @SideOnly(Side.CLIENT)
    private static void clearPortalOverlay(Entity entity) {
        // The HUD and camera both interpolate these counters. Nausea uses the same camera effect.
        if (entity instanceof EntityPlayerSP player && !player.isPotionActive(Potion.confusion)) {
            player.prevTimeInPortal = player.timeInPortal = 0;
        }
    }
}
