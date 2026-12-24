package dev.immersiveportals.classic.compat;

import java.util.Objects;

import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.Tessellator;
import net.minecraft.entity.Entity;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.MathHelper;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.DimensionManager;
import net.minecraftforge.common.util.ForgeDirection;

import org.lwjgl.opengl.GL11;

import com.science.gtnl.client.portalgun.PortalGunPortalFx;
import com.science.gtnl.client.portalgun.PortalGunPortalFx.Pose;
import com.science.gtnl.common.entity.EntityPortalGunPortal;
import com.science.gtnl.common.portalgun.PortalGunGeometry;
import com.science.gtnl.common.portalgun.PortalGunPlacement;
import com.science.gtnl.common.render.entity.PortalGunDoorRender;
import com.science.gtnl.common.render.entity.PortalGunPortalRender;
import com.science.gtnl.common.render.entity.PortalGunSpriteRender;
import com.science.gtnl.common.render.entity.PortalGunVortexRender;
import com.science.gtnl.config.ClientConfig;
import com.science.gtnl.config.ItemConfig;
import com.science.gtnl.utils.enums.PortalGunPortalEffect;

import cpw.mods.fml.common.Optional;
import cpw.mods.fml.common.eventhandler.EventPriority;
import cpw.mods.fml.common.eventhandler.SubscribeEvent;
import cpw.mods.fml.relauncher.Side;
import cpw.mods.fml.relauncher.SideOnly;
import dev.immersiveportals.classic.api.PortalAttachment;
import dev.immersiveportals.classic.client.ClientPortals;
import dev.immersiveportals.classic.compat.LivePortalLinks.State;
import dev.immersiveportals.classic.config.PortalConfig;
import dev.immersiveportals.classic.core.geom.PolygonShape;
import dev.immersiveportals.classic.core.math.Frame3D;
import dev.immersiveportals.classic.core.math.Vec3D;
import dev.immersiveportals.classic.core.portal.PortalSnapshot;
import dev.immersiveportals.classic.travel.PortalTravelEvent;

public class GtnlPortals {

    private static final double DEFAULT_WIDTH = 1.14;
    private static final double DEFAULT_HEIGHT = 1.88;
    private static final int ELLIPSE_SEGMENTS = 48;
    private static final double MATCH_RADIUS_SQ = 0.35 * 0.35;
    private static final double DOOR_SEAM_PAD = 0.003;
    private static final float SPRITE_REVEAL_DELAY = 1.5F;
    private static final float SPRITE_REVEAL_TICKS = 6.5F;
    private static final double SPRITE_APERTURE_RATIO = 0.72;
    private static final double SPRITE_FEATHER_WIDTH = 0.09;
    private static final float SPRITE_GLOW_ALPHA = 0.3F;

    private static final PolygonShape APERTURE = PolygonShape.ellipse(DEFAULT_WIDTH, DEFAULT_HEIGHT, ELLIPSE_SEGMENTS);

    public interface NativePortal {

        boolean ipclassic$linksTo(Entity other);

        boolean ipclassic$canTeleport(Entity traveler, int tick);

        void ipclassic$markPassed();
    }

    public record Visual(boolean hidden, boolean rectangular, double halfWidth, double halfHeight, double lift,
        double push) {

        public static final Visual HIDDEN = new Visual(true, false, 0, 0, 0, 0);
    }

    private GtnlPortals() {}

    /** Skip the native proximity scan only after confirming both loaded instances and their reciprocal placements. */
    @Optional.Method(modid = Mods.Id.GTNL)
    public static boolean sync(EntityPortalGunPortal entity, PortalGunPlacement destination) {
        if (entity == null || !(entity.worldObj instanceof WorldServer world)) return false;
        var link = LivePortalLinks.find(entity);
        if (!PortalConfig.gtnlPortals || destination == null
            || entity.isDead
            || entity.closing()
            || !(entity instanceof NativePortal nativePortal)) {
            if (link != null) {
                if (PortalConfig.gtnlPortals && !entity.isDead && entity.closing()) link.state(State.CLOSING, true);
                else LivePortalLinks.remove(entity);
            }
            return false;
        }
        var target = DimensionManager.getWorld(destination.dimension());
        if (target == null || world.getEntityByID(entity.getEntityId()) != entity) {
            if (link != null) LivePortalLinks.remove(entity);
            return false;
        }
        if (link != null) {
            if (link.other(entity) instanceof EntityPortalGunPortal partner && partner.worldObj == target
                && !partner.isDead
                && partner.pair() == entity.pair()
                && Objects.equals(partner.gunId(), entity.gunId())
                && target.getEntityByID(partner.getEntityId()) == partner
                && nativePortal.ipclassic$linksTo(partner)
                && partner instanceof NativePortal peer
                && peer.ipclassic$linksTo(entity)
                && link.binding()
                    .active()) {
                if (partner.closing()) {
                    link.state(State.CLOSING, true);
                    return true;
                }
                return link.active();
            }
            LivePortalLinks.remove(entity);
        }
        var peer = partner(entity, target, destination);
        if (peer == null) return false;
        var attachment = new PortalAttachment(Mods.Id.GTNL, entity.getEntityId(), peer.getEntityId());
        var first = portalFrame(entity.posX, entity.posY, entity.posZ, entity.facing(), entity.up());
        var second = portalFrame(peer.posX, peer.posY, peer.posZ, peer.facing(), peer.up());
        return LivePortalLinks
            .connect(world, entity, first, target, peer, second, APERTURE, attachment, State.ACTIVE, true, true)
            != null;
    }

    @Optional.Method(modid = Mods.Id.GTNL)
    private static EntityPortalGunPortal partner(EntityPortalGunPortal entity, WorldServer target,
        PortalGunPlacement destination) {
        if (!target.blockExists(
            MathHelper.floor_double(destination.x()),
            MathHelper.floor_double(destination.y()),
            MathHelper.floor_double(destination.z()))) return null;
        for (Object candidate : target
            .getEntitiesWithinAABB(EntityPortalGunPortal.class, PortalGunGeometry.bounds(destination))) {
            if (candidate == entity || !(candidate instanceof EntityPortalGunPortal peer)
                || peer.isDead
                || peer.closing()
                || peer.pair() != entity.pair()
                || !Objects.equals(peer.gunId(), entity.gunId())
                || target.getEntityByID(peer.getEntityId()) != peer) continue;
            if (matches(destination, peer) && peer instanceof NativePortal portal && portal.ipclassic$linksTo(entity))
                return peer;
        }
        return null;
    }

    @Optional.Method(modid = Mods.Id.GTNL)
    public static boolean matches(PortalGunPlacement link, Entity candidate) {
        return link != null && candidate instanceof EntityPortalGunPortal peer
            && peer.worldObj.provider.dimensionId == link.dimension()
            && peer.facing() == link.facing()
            && peer.up() == link.up()
            && Math.abs(peer.posX - link.x()) < 1e-5
            && Math.abs(peer.posY - link.y()) < 1e-5
            && Math.abs(peer.posZ - link.z()) < 1e-5;
    }

    public static class Travel {

        @SubscribeEvent(priority = EventPriority.HIGHEST)
        @Optional.Method(modid = Mods.Id.GTNL)
        public void before(PortalTravelEvent.Pre event) {
            var attachment = event.face.group()
                .attachment();
            if (attachment == null || !Mods.Id.GTNL.equals(attachment.provider())) return;
            var anchor = event.source.getEntityByID(attachment.endpoint(event.face.role()));
            var link = LivePortalLinks.find(anchor);
            if (!(anchor instanceof NativePortal portal) || link == null
                || !link.active()
                || link.binding()
                    .group() != event.face.group()
                || !portal.ipclassic$canTeleport(
                    event.entity,
                    MinecraftServer.getServer()
                        .getTickCounter())) {
                event.setCanceled(true);
            }
        }

        @SubscribeEvent
        @Optional.Method(modid = Mods.Id.GTNL)
        public void after(PortalTravelEvent.Post event) {
            var attachment = event.face.group()
                .attachment();
            if (attachment == null || !Mods.Id.GTNL.equals(attachment.provider())) return;
            var anchor = event.source.getEntityByID(attachment.endpoint(event.face.role()));
            if (!(anchor instanceof EntityPortalGunPortal gate) || !(gate instanceof NativePortal portal)) return;
            int tick = MinecraftServer.getServer()
                .getTickCounter();
            var data = event.entity.getEntityData();
            data.setInteger("gtnl.portalGunCooldown", tick + EntityPortalGunPortal.ARRIVAL_COOLDOWN);
            data.setString("gtnl.portalGunPair", EntityPortalGunPortal.pairKey(gate.gunId(), gate.pair()));
            data.setInteger("gtnl.portalGunPairUntil", tick + ItemConfig.portal_gun.pairCooldownTicks);
            event.entity.fallDistance = 0;
            portal.ipclassic$markPassed();
            var link = LivePortalLinks.find(anchor);
            if (link != null && link.binding()
                .group() == event.face.group() && link.other(anchor) instanceof NativePortal peer)
                peer.ipclassic$markPassed();
        }
    }

    private static Frame3D portalFrame(double x, double y, double z, ForgeDirection facing, ForgeDirection up) {
        Vec3D normal = new Vec3D(facing.offsetX, facing.offsetY, facing.offsetZ);
        Vec3D axisV = new Vec3D(up.offsetX, up.offsetY, up.offsetZ);
        Vec3D axisU = axisV.cross(normal);
        if (axisU.lengthSquared() < 1.0e-6) {
            axisV = Math.abs(normal.y()) < 0.9 ? Vec3D.UNIT_Y : Vec3D.UNIT_Z;
            axisU = axisV.cross(normal);
        }
        return Frame3D.orthonormal(new Vec3D(x, y, z), axisU, axisV);
    }

    /** Returns dynamic client aperture geometry and reveal timing, or null for non-GTNL portals. */
    @SideOnly(Side.CLIENT)
    @Optional.Method(modid = Mods.Id.GTNL)
    public static Visual visual(PortalSnapshot portal, float partialTicks) {
        if (!PortalConfig.gtnlPortals || portal == null) return null;
        var face = ClientPortals.attached(portal.id());
        if (face == null || !Mods.Id.GTNL.equals(
            face.group()
                .attachment()
                .provider()))
            return null;
        var world = Minecraft.getMinecraft().theWorld;
        int dimension = Integer.parseInt(portal.dimension());
        int id = face.group()
            .attachment()
            .endpoint(face.role());
        Entity nativeEntity = world != null && world.provider.dimensionId == dimension ? world.getEntityByID(id) : null;
        if (nativeEntity == null && ClientPortals.terrain()
            .blocks(dimension) instanceof World scene) nativeEntity = scene.getEntityByID(id);
        if (!(nativeEntity instanceof EntityPortalGunPortal entity) || entity.isDead || !matchesOrigin(portal, entity))
            return null;

        PortalGunPortalEffect effect = ClientConfig.portalGunPortalEffect;
        float ticks = entity.ticksExisted + partialTicks;
        float close = entity.closeProgress(partialTicks, PortalGunPortalFx.closeTicks(effect));
        Pose pose = PortalGunPortalFx.pose(effect, entity.sincePass(partialTicks), close);
        double lift = entity.up() == ForgeDirection.UP ? PortalGunPortalRender.lift(effect, roomAbove(entity)) : 0.0;
        ForgeDirection facing = entity.facing();
        Vec3D normal = portal.frame()
            .normal();
        double sideSign = normal.x() * facing.offsetX + normal.y() * facing.offsetY + normal.z() * facing.offsetZ >= 0
            ? 1.0
            : -1.0;
        double push = pose.push() * sideSign;

        return switch (effect.kind) {
            case FRAMED -> {
                float open = clampUnit(ticks / PortalGunDoorRender.DOOR_OPEN_TICKS);
                double halfW = PortalGunDoorRender.DOOR_HALF_WIDTH * PortalGunDoorRender.doorWidth(open, close);
                double halfH = PortalGunDoorRender.DOOR_HALF_HEIGHT * PortalGunDoorRender.doorHeight(open, close);
                double innerW = halfW - PortalGunDoorRender.DOOR_INSET;
                double innerH = halfH - PortalGunDoorRender.DOOR_INSET;
                if (innerW <= 0.01 || innerH <= 0.01) yield Visual.HIDDEN;
                yield new Visual(
                    false,
                    true,
                    (innerW + DOOR_SEAM_PAD) * pose.sx(),
                    (innerH + DOOR_SEAM_PAD) * pose.sy(),
                    lift,
                    push);
            }
            case VORTEX -> {
                float open = clampUnit(ticks / PortalGunVortexRender.OPEN_TICKS);
                float size = PortalGunVortexRender.size(open, close);
                if (size <= 0.02F) yield Visual.HIDDEN;
                yield new Visual(
                    false,
                    false,
                    PortalGunVortexRender.INTERIOR * PortalGunVortexRender.RX * size * pose.sx(),
                    PortalGunVortexRender.INTERIOR * PortalGunVortexRender.RY * size * pose.sy(),
                    lift,
                    push);
            }
            default -> {
                float open = entity.openProgress(partialTicks);
                float ws = PortalGunSpriteRender.widthScale(open, close);
                float hs = PortalGunSpriteRender.heightScale(open, close);
                double reveal = spriteReveal(ticks);
                if (reveal <= 0.02 || ws <= 0.02F || hs <= 0.02F) yield Visual.HIDDEN;
                yield new Visual(
                    false,
                    false,
                    effect.halfWidth() * SPRITE_APERTURE_RATIO * reveal * ws * pose.sx(),
                    effect.halfHeight() * SPRITE_APERTURE_RATIO * reveal * hs * pose.sy(),
                    lift,
                    push);
            }
        };
    }

    @SideOnly(Side.CLIENT)
    @Optional.Method(modid = Mods.Id.GTNL)
    public static boolean hideInterior(EntityPortalGunPortal entity) {
        if (!PortalConfig.gtnlPortals || !PortalConfig.renderPortals || entity == null || entity.worldObj == null) {
            return false;
        }
        Vec3D center = new Vec3D(entity.posX, entity.posY, entity.posZ);
        for (var face : ClientPortals.nearby(entity.worldObj.provider.dimensionId, center, 0.15)) {
            var attachment = face.group()
                .attachment();
            if (attachment != null && Mods.Id.GTNL.equals(attachment.provider())
                && attachment.endpoint(face.role()) == entity.getEntityId()
                && matchesOrigin(face.portal(), entity)) return true;
        }
        return false;
    }

    private static boolean matchesOrigin(PortalSnapshot portal, Entity entity) {
        var origin = portal.frame()
            .origin();
        double dx = entity.posX - origin.x();
        double dy = entity.posY - origin.y();
        double dz = entity.posZ - origin.z();
        return dx * dx + dy * dy + dz * dz <= MATCH_RADIUS_SQ;
    }

    /** Returns +1 on the +facing side and -1 on the opposite side to offset rims clear of the portal plane. */
    @SideOnly(Side.CLIENT)
    @Optional.Method(modid = Mods.Id.GTNL)
    public static double cameraSign(EntityPortalGunPortal portal, double x, double y, double z) {
        ForgeDirection facing = portal.facing();
        double dot = -(x * facing.offsetX + y * facing.offsetY + z * facing.offsetZ);
        return dot >= 0 ? 1.0 : -1.0;
    }

    /** Renders GTNL swirl sprites as a hollow feathered border ring during portal reveal. */
    @SideOnly(Side.CLIENT)
    @Optional.Method(modid = Mods.Id.GTNL)
    public static boolean drawSpriteRim(EntityPortalGunPortal portal, PortalGunPortalEffect effect, double x, double y,
        double z, float partialTicks, float close, Pose pose) {
        if (!hideInterior(portal)) return false;
        float ticks = portal.ticksExisted + partialTicks;
        double reveal = spriteReveal(ticks);
        if (reveal <= 0.02) return false;
        float open = portal.openProgress(partialTicks);
        float ws = PortalGunSpriteRender.widthScale(open, close);
        float hs = PortalGunSpriteRender.heightScale(open, close);
        if (ws <= 0.01F || hs <= 0.01F) return true;

        int frame = PortalGunPortalRender.sheetFrame(effect, ticks);
        double vTop = frame / (double) effect.frames;
        double vBottom = (frame + 1) / (double) effect.frames;
        double vMid = 0.5 * (vTop + vBottom);
        double vHalf = 0.5 * (vBottom - vTop);
        double halfW = effect.halfWidth();
        double halfH = effect.halfHeight();
        double rHole = Math.max(0.0, SPRITE_APERTURE_RATIO * reveal - 0.01);
        double rFeather = Math.min(1.0, rHole + SPRITE_FEATHER_WIDTH);

        PortalGunPortalRender.begin(portal, x, y, z, pose);
        try {
            GL11.glTranslated(0, 0, cameraSign(portal, x, y, z) * 0.006);
            GL11.glScalef(ws, hs, 1F);
            PortalGunPortalRender.bind(effect);
            GL11.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA);
            drawSpriteAnnulus(halfW, halfH, vMid, vHalf, rHole, rFeather, 1F);
            GL11.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE);
            drawSpriteAnnulus(halfW, halfH, vMid, vHalf, rHole, rFeather, SPRITE_GLOW_ALPHA);
        } finally {
            PortalGunPortalRender.end();
        }
        return true;
    }

    @SideOnly(Side.CLIENT)
    private static void drawSpriteAnnulus(double halfW, double halfH, double vMid, double vHalf, double rHole,
        double rFeather, float alpha) {
        Tessellator tessellator = Tessellator.instance;
        tessellator.startDrawingQuads();
        for (int k = 0; k < ELLIPSE_SEGMENTS; k++) {
            double a0 = 2.0 * Math.PI * k / ELLIPSE_SEGMENTS;
            double a1 = 2.0 * Math.PI * (k + 1) / ELLIPSE_SEGMENTS;
            double c0 = Math.cos(a0);
            double s0 = Math.sin(a0);
            double c1 = Math.cos(a1);
            double s1 = Math.sin(a1);
            // Soft feathered inner band so the portal aperture blends cleanly into the animated swirl.
            if (rFeather > rHole + 1.0e-4) {
                annulusQuad(tessellator, halfW, halfH, vMid, vHalf, c0, s0, c1, s1, rHole, rFeather, 0F, alpha);
            }
            if (1.0 > rFeather + 1.0e-4) {
                annulusQuad(tessellator, halfW, halfH, vMid, vHalf, c0, s0, c1, s1, rFeather, 1.0, alpha, alpha);
            }
        }
        tessellator.draw();
    }

    @SideOnly(Side.CLIENT)
    private static void annulusQuad(Tessellator tessellator, double halfW, double halfH, double vMid, double vHalf,
        double c0, double s0, double c1, double s1, double rIn, double rOut, float innerAlpha, float outerAlpha) {
        tessellator.setColorRGBA_F(1F, 1F, 1F, innerAlpha);
        tessellator
            .addVertexWithUV(rIn * c0 * halfW, rIn * s0 * halfH, 0, 0.5 + 0.5 * rIn * c0, vMid - vHalf * rIn * s0);
        tessellator
            .addVertexWithUV(rIn * c1 * halfW, rIn * s1 * halfH, 0, 0.5 + 0.5 * rIn * c1, vMid - vHalf * rIn * s1);
        tessellator.setColorRGBA_F(1F, 1F, 1F, outerAlpha);
        tessellator
            .addVertexWithUV(rOut * c1 * halfW, rOut * s1 * halfH, 0, 0.5 + 0.5 * rOut * c1, vMid - vHalf * rOut * s1);
        tessellator
            .addVertexWithUV(rOut * c0 * halfW, rOut * s0 * halfH, 0, 0.5 + 0.5 * rOut * c0, vMid - vHalf * rOut * s0);
    }

    private static float clampUnit(float value) {
        return Math.max(0F, Math.min(1F, value));
    }

    private static double spriteReveal(float ticks) {
        if (ticks <= SPRITE_REVEAL_DELAY) return 0.0;
        double t = Math.min(1.0, (ticks - SPRITE_REVEAL_DELAY) / SPRITE_REVEAL_TICKS);
        return 1.0 - Math.pow(1.0 - t, 3.0);
    }

    @SideOnly(Side.CLIENT)
    @Optional.Method(modid = Mods.Id.GTNL)
    private static boolean roomAbove(EntityPortalGunPortal portal) {
        World world = portal.worldObj;
        int x = MathHelper.floor_double(portal.posX);
        int z = MathHelper.floor_double(portal.posZ);
        int y = MathHelper.floor_double(portal.posY + PortalGunGeometry.HEIGHT / 2.0);
        return world.getBlock(x, y, z)
            .getCollisionBoundingBoxFromPool(world, x, y, z) == null;
    }
}
