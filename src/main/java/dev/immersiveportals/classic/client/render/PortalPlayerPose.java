package dev.immersiveportals.classic.client.render;

import java.lang.ref.WeakReference;

import net.minecraft.client.Minecraft;
import net.minecraft.client.entity.EntityClientPlayerMP;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.util.MathHelper;
import net.minecraftforge.client.MinecraftForgeClient;

import org.lwjgl.opengl.GL11;

import dev.immersiveportals.classic.api.client.RenderViews;
import dev.immersiveportals.classic.core.math.Box3D;
import dev.immersiveportals.classic.core.math.Quat;
import dev.immersiveportals.classic.core.math.Vec3D;
import dev.immersiveportals.classic.core.math.Warp;

public class PortalPlayerPose {

    private static final float PIVOT = 1.62F;
    private static final Frame FRAME = new Frame();
    private static Landing landing;

    private final float body;
    private final float head;
    private final float pitch;
    private final Quat rotation;

    public record Cape(Vec3D previous, Vec3D current) {

        public static Cape capture(EntityClientPlayerMP player, Quat rotation) {
            var before = new Vec3D(
                player.field_71091_bM - player.prevPosX,
                player.field_71096_bN - player.prevPosY,
                player.field_71097_bO - player.prevPosZ);
            var after = new Vec3D(
                player.field_71094_bP - player.posX,
                player.field_71095_bQ - player.posY,
                player.field_71085_bR - player.posZ);
            return new Cape(rotate(before, rotation), rotate(after, rotation));
        }

        private static Vec3D rotate(Vec3D offset, Quat rotation) {
            return offset.maxAbsComponent() <= 10 ? rotation.rotate(offset) : Vec3D.ZERO;
        }

        public void place(EntityClientPlayerMP player) {
            player.field_71091_bM = player.prevPosX + previous.x();
            player.field_71096_bN = player.prevPosY + previous.y();
            player.field_71097_bO = player.prevPosZ + previous.z();
            player.field_71094_bP = player.posX + current.x();
            player.field_71095_bQ = player.posY + current.y();
            player.field_71085_bR = player.posZ + current.z();
        }
    }

    private static float turn(float previous, float current, float partial) {
        return previous + MathHelper.wrapAngleTo180_float(current - previous) * partial;
    }

    private static float relativeYaw(EntityLivingBase player, float partial) {
        float body = turn(player.prevRenderYawOffset, player.renderYawOffset, partial);
        float head = turn(player.prevRotationYawHead, player.rotationYawHead, partial);
        return MathHelper.wrapAngleTo180_float(head - body);
    }

    /*
     * Keep only the most recent world draw to exclude menu previews and stale poses.
     */
    private static class Frame {

        private WeakReference<EntityClientPlayerMP> owner = new WeakReference<>(null);
        private int tick;
        private float body;
        private float head;
        private float pitch;

        private void record(EntityClientPlayerMP player, float partial) {
            if (owner.get() != player) owner = new WeakReference<>(player);
            tick = player.ticksExisted;
            body = turn(player.prevRenderYawOffset, player.renderYawOffset, partial);
            head = turn(player.prevRotationYawHead, player.rotationYawHead, partial);
            pitch = player.prevRotationPitch + (player.rotationPitch - player.prevRotationPitch) * partial;
        }

        private boolean matches(EntityClientPlayerMP player) {
            return owner.get() == player && player.ticksExisted >= tick
                && player.ticksExisted - tick <= 1
                && Float.isFinite(body)
                && Float.isFinite(head)
                && Float.isFinite(pitch);
        }
    }

    private static class Landing {

        private final WeakReference<EntityClientPlayerMP> owner;
        private final Vec3D axis;
        private final double angle;
        private final float head;
        private final float pitch;

        private Landing(EntityClientPlayerMP player, Quat warp, PortalPlayerPose source) {
            owner = new WeakReference<>(player);
            /*
             * Use the incoming look because vanilla can turn the torso before the first destination draw.
             */
            var tilt = warp.mul(source.rotation)
                .mul(Quat.axisAngleDegrees(Vec3D.UNIT_Y, player.rotationYawHead - source.body))
                .normalized()
                .canonical();
            axis = tilt.axis();
            angle = tilt.isIdentity() ? 0 : tilt.angle();
            head = MathHelper.wrapAngleTo180_float(source.head);
            pitch = source.pitch - player.rotationPitch;
            PortalCameraTrace
                .includeModelTurn(Math.max(Math.toDegrees(angle), Math.max(Math.abs(head), Math.abs(pitch))));
        }

        /*
         * Restore the native head-to-body yaw as the model and its clipping bounds settle together.
         */
        private Quat rotation(double remaining, float yaw) {
            var tilt = Quat.axisAngle(axis, angle * remaining);
            return yaw == 0 ? tilt : tilt.mul(Quat.axisAngleDegrees(Vec3D.UNIT_Y, -yaw * remaining));
        }
    }

    private PortalPlayerPose(EntityClientPlayerMP player, float sourcePitch, Landing previous) {
        boolean recent = FRAME.matches(player);
        body = recent ? FRAME.body : player.renderYawOffset;
        float yaw = MathHelper.wrapAngleTo180_float((recent ? FRAME.head : player.rotationYawHead) - body);
        float gaze = recent ? FRAME.pitch : sourcePitch;
        double remaining = PortalCameraTrace.turnRemaining();
        if (previous != null && previous.owner.get() == player && remaining > 0) {
            rotation = previous.rotation(remaining, yaw);
            head = yaw + (float) ((previous.head - yaw) * remaining);
            pitch = MathHelper.clamp_float(gaze + (float) (previous.pitch * remaining), -90, 90);
        } else {
            rotation = Quat.IDENTITY;
            head = yaw;
            pitch = gaze;
        }
    }

    /*
     * Third-person model offsets share the camera's sampled turn, including the first frame after a respawn.
     */
    public static PortalPlayerPose capture(EntityClientPlayerMP player, float sourcePitch) {
        var previous = landing;
        landing = null;
        int perspective = Minecraft.getMinecraft().gameSettings.thirdPersonView;
        var source = perspective != 0 && Float.isFinite(player.renderYawOffset)
            && Float.isFinite(player.rotationYawHead)
            && Float.isFinite(sourcePitch) ? new PortalPlayerPose(player, sourcePitch, previous) : null;
        FRAME.owner.clear();
        return source;
    }

    protected static Class<?> landingType() {
        return Landing.class;
    }

    public void arrive(EntityClientPlayerMP player, Quat warp) {
        if (PortalCameraTrace.turnRemaining() > 0) landing = new Landing(player, warp, this);
    }

    private static boolean viewer(EntityClientPlayerMP player) {
        var view = RenderViews.current();
        return (view == null || view.depth() == 1) && player.ridingEntity == null
            && player.riddenByEntity == null
            && PortalPlayerPass.viewer(player)
            && !PortalCompatibility.renderingShadows();
    }

    private static boolean active(EntityClientPlayerMP player) {
        return landing != null && landing.owner.get() == player && PortalCameraTrace.turnRemaining() > 0;
    }

    private static boolean drawing(EntityLivingBase entity) {
        return entity instanceof EntityClientPlayerMP player && active(player)
            && MinecraftForgeClient.getRenderPass() >= 0
            && viewer(player);
    }

    public static float head(EntityLivingBase entity, float yaw, float partial) {
        return drawing(entity)
            ? yaw + (float) ((landing.head - relativeYaw(entity, partial)) * PortalCameraTrace.turnRemaining())
            : yaw;
    }

    public static float pitch(EntityLivingBase entity, float pitch, float partial) {
        return drawing(entity)
            ? MathHelper.clamp_float(pitch + (float) (landing.pitch * PortalCameraTrace.turnRemaining()), -90, 90)
            : pitch;
    }

    public static void rotate(EntityLivingBase entity, float partial) {
        if (!(entity instanceof EntityClientPlayerMP player) || MinecraftForgeClient.getRenderPass() < 0
            || !viewer(player)) return;
        FRAME.record(player, partial);
        if (!active(player)) return;
        double remaining = PortalCameraTrace.turnRemaining();
        float yaw = MathHelper.wrapAngleTo180_float(FRAME.head - FRAME.body);
        if (landing.angle == 0 && yaw == 0) return;
        var axis = landing.axis;
        /*
         * RenderPlayer has already subtracted yOffset from the model origin.
         */
        GL11.glTranslatef(0, PIVOT, 0);
        if (landing.angle != 0) GL11.glRotated(Math.toDegrees(landing.angle * remaining), axis.x(), axis.y(), axis.z());
        if (yaw != 0) GL11.glRotated(-yaw * remaining, 0, 1, 0);
        GL11.glTranslatef(0, -PIVOT, 0);
    }

    protected static Box3D body(EntityClientPlayerMP player, float partial) {
        if (!active(player) || !viewer(player)) return null;
        float yaw = relativeYaw(player, partial);
        if (landing.angle == 0 && yaw == 0) return null;
        var box = player.boundingBox;
        var pivot = new Vec3D(player.posX, player.posY + (PIVOT - player.yOffset), player.posZ);
        double t = 1.0 - partial;
        var point = player.ticksExisted == 0 ? pivot
            : pivot.add(
                (player.lastTickPosX - player.posX) * t,
                (player.lastTickPosY - player.posY) * t,
                (player.lastTickPosZ - player.posZ) * t);
        return Warp.between(pivot, point, landing.rotation(PortalCameraTrace.turnRemaining(), yaw), 1, null)
            .applyBox(new Box3D(box.minX, box.minY, box.minZ, box.maxX, box.maxY, box.maxZ));
    }
}
