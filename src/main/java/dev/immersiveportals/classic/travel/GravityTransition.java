package dev.immersiveportals.classic.travel;

import net.minecraft.entity.Entity;
import net.minecraft.entity.player.EntityPlayer;

import dev.immersiveportals.classic.core.math.Quat;
import dev.immersiveportals.classic.core.math.Vec3D;

public class GravityTransition {

    public static final int DURATION = 8;
    public static final int ROLL_DURATION = 16;
    private static final double ROLL_RATE = 10.0;
    private final int dimension;
    private final int started;
    private long startedNanos;
    private final Quat tilt;
    private final float roll;
    private double visualRemaining = 1;

    public GravityTransition(int dimension, int started, Quat tilt, float roll) {
        this.dimension = dimension;
        this.started = started;
        this.startedNanos = Math.abs(roll) < 0.001F ? 0 : System.nanoTime();
        this.tilt = tilt;
        this.roll = roll;
    }

    public interface Carrier {

        public GravityTransition ipclassic$getGravity();

        public void ipclassic$setGravity(GravityTransition transition);
    }

    public record Progress(Vec3D initialUp, int elapsed) {}

    public static Progress progress(Entity entity) {
        if (!(entity instanceof Carrier carrier)) return null;
        var state = carrier.ipclassic$getGravity();
        if (state == null || state.tilt.isIdentity() || state.remaining(entity, 0, DURATION) <= 0) return null;
        return new Progress(state.tilt.rotate(Vec3D.UNIT_Y), entity.ticksExisted - state.started);
    }

    public static void start(Entity entity, Quat tilt, float roll) {
        resume(entity, tilt, roll, 0);
    }

    public static void resume(Entity entity, Quat tilt, float roll, int elapsed) {
        if (entity instanceof Carrier carrier) {
            boolean hasTilt = !tilt.isIdentity();
            boolean hasRoll = Math.abs(roll) >= 0.001F;
            int limit = hasRoll ? ROLL_DURATION : DURATION;
            if (elapsed < 0 || elapsed >= limit || !hasTilt && !hasRoll) {
                carrier.ipclassic$setGravity(null);
                return;
            }
            var state = new GravityTransition(entity.dimension, entity.ticksExisted - elapsed, tilt, roll);
            /*
             * Keep gravity on the entity clock and start the visual spring on the first visible frame.
             */
            if (hasRoll && entity instanceof EntityPlayer && entity.worldObj != null && entity.worldObj.isRemote)
                state.startedNanos = 0;
            carrier.ipclassic$setGravity(state);
        }
    }

    public static double redirect(Entity entity, double nextMotionY, Carrier carrier) {
        GravityTransition state = carrier.ipclassic$getGravity();
        if (state == null) {
            return nextMotionY;
        }
        double physicsRemaining = state.remaining(entity, 0, DURATION);
        if (physicsRemaining <= 0) {
            // The camera uses real time. An inherited physical age must not shorten a fresh roll.
            if (entity.dimension != state.dimension || Math.abs(state.roll) < 0.001F || state.rollExpired(entity)) {
                carrier.ipclassic$setGravity(null);
            }
            return nextMotionY;
        }
        if (state.tilt.isIdentity() || entity.onGround
            || entity.ridingEntity != null
            || entity instanceof EntityPlayer player && player.capabilities.isFlying) {
            return nextMotionY;
        }
        Vec3D up = state.up(physicsRemaining);
        double change = nextMotionY - entity.motionY;
        entity.motionX += up.x() * change;
        entity.motionZ += up.z() * change;
        return entity.motionY + up.y() * change;
    }

    public static Vec3D up(Entity entity) {
        if (entity instanceof Carrier carrier && carrier.ipclassic$getGravity() != null) {
            GravityTransition state = carrier.ipclassic$getGravity();
            double remaining = state.remaining(entity, 0, DURATION);
            if (remaining > 0 && !state.tilt.isIdentity()) {
                return state.up(remaining);
            }
        }
        return Vec3D.UNIT_Y;
    }

    /**
     * A chained transfer must use the previous camera sample without advancing or starting the visual spring.
     */
    public static float displayedRoll(Entity entity) {
        if (!(entity instanceof Carrier carrier)) return 0;
        var state = carrier.ipclassic$getGravity();
        if (state == null || state.dimension != entity.dimension
            || Math.abs(state.roll) < 0.001F
            || state.visualRemaining < 0.001) return 0;
        return (float) (state.roll * state.visualRemaining);
    }

    public static void followRoll(Entity entity, double remaining) {
        if (!(entity instanceof Carrier carrier)) return;
        var state = carrier.ipclassic$getGravity();
        if (state == null || state.dimension != entity.dimension || Math.abs(state.roll) < .001F) return;
        if (state.startedNanos == 0) state.startedNanos = System.nanoTime();
        state.visualRemaining = Math.min(state.visualRemaining, Math.max(0, remaining));
    }

    public static float cameraRoll(Entity entity, float partialTick) {
        if (entity instanceof Carrier carrier && carrier.ipclassic$getGravity() != null) {
            GravityTransition state = carrier.ipclassic$getGravity();
            if (Math.abs(state.roll) < 0.001F || entity.dimension != state.dimension) return 0;
            // Critically damped spring decay: (1 + k*t) * e^(-k*t) matching reference roll feel.
            long now = System.nanoTime();
            if (state.startedNanos == 0) {
                if (state.rollExpired(entity)) {
                    carrier.ipclassic$setGravity(null);
                    return 0;
                }
                state.startedNanos = now;
            }
            double t = Math.max(0, (now - state.startedNanos) * 1e-9);
            double weight = (1.0 + ROLL_RATE * t) * Math.exp(-ROLL_RATE * t);
            state.visualRemaining = Math.min(state.visualRemaining, weight);
            if (state.visualRemaining < 0.001) {
                if (state.remaining(entity, 0, DURATION) <= 0) carrier.ipclassic$setGravity(null);
                return 0;
            }
            return (float) (state.roll * state.visualRemaining);
        }
        return 0;
    }

    private boolean rollExpired(Entity entity) {
        return startedNanos == 0 ? entity.ticksExisted - started >= DURATION + ROLL_DURATION
            : System.nanoTime() - startedNanos >= 1_000_000_000L;
    }

    private Vec3D up(double remaining) {
        return Quat.slerp(Quat.IDENTITY, tilt, remaining)
            .rotate(Vec3D.UNIT_Y);
    }

    private double remaining(Entity entity, float partialTick, int duration) {
        int age = entity.ticksExisted - started;
        if (entity.dimension != dimension || age < 0 || age >= duration) {
            return 0;
        }
        double t = (age + Math.max(0, Math.min(1, partialTick))) / duration;
        return 1 - t * t * (3 - 2 * t);
    }
}
