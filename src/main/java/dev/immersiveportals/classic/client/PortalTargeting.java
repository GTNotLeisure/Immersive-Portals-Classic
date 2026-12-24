package dev.immersiveportals.classic.client;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import net.minecraft.block.Block;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.OpenGlHelper;
import net.minecraft.client.renderer.RenderBlocks;
import net.minecraft.client.renderer.RenderGlobal;
import net.minecraft.client.renderer.Tessellator;
import net.minecraft.client.renderer.texture.TextureMap;
import net.minecraft.init.Blocks;
import net.minecraft.util.AxisAlignedBB;
import net.minecraft.util.MathHelper;
import net.minecraft.util.MovingObjectPosition;
import net.minecraft.world.IBlockAccess;
import net.minecraft.world.World;
import net.minecraftforge.client.ForgeHooksClient;

import org.lwjgl.opengl.GL11;

import cpw.mods.fml.common.Optional;
import dev.immersiveportals.classic.ImmersivePortals;
import dev.immersiveportals.classic.api.PortalContext;
import dev.immersiveportals.classic.api.PortalFace;
import dev.immersiveportals.classic.api.client.PortalTargets;
import dev.immersiveportals.classic.api.client.RenderViews;
import dev.immersiveportals.classic.client.render.PortalRenderAccess;
import dev.immersiveportals.classic.client.render.PortalRenderState;
import dev.immersiveportals.classic.client.render.PortalTessellatorState;
import dev.immersiveportals.classic.compat.ConduitMenu;
import dev.immersiveportals.classic.compat.MachineMenus;
import dev.immersiveportals.classic.compat.Mods;
import dev.immersiveportals.classic.compat.PortalWaila;
import dev.immersiveportals.classic.compat.StorageInteractions;
import dev.immersiveportals.classic.config.PortalConfig;
import dev.immersiveportals.classic.core.math.Vec3D;
import dev.immersiveportals.classic.core.plan.ViewPlanner;
import dev.immersiveportals.classic.core.portal.GroupRole;
import dev.immersiveportals.classic.core.portal.PortalGroupLayout;
import dev.immersiveportals.classic.core.portal.PortalSnapshot;
import dev.immersiveportals.classic.net.PortalNetwork;
import dev.immersiveportals.classic.net.UseMessage;
import dev.immersiveportals.classic.net.UseMessage.Action;
import dev.immersiveportals.classic.net.UseMessage.Aim;
import dev.immersiveportals.classic.portal.BlockBounds;
import dev.immersiveportals.classic.portal.LoadedRay;
import dev.immersiveportals.classic.portal.PortalMenuView;
import dev.immersiveportals.classic.portal.PortalRay;
import dev.immersiveportals.classic.travel.TravelMessage;

public class PortalTargeting {

    private static MovingObjectPosition opening;
    private static UUID face;
    private static Aim aim;
    private static PortalRay selection;
    private static PortalRay entranceRay;
    private static boolean tracedLiquids;
    private static float tracePartial;
    private static Vec3D traceEye;
    private static Vec3D traceLook;
    private static TargetView target;
    private static boolean inspected;
    private static TargetView alternate;
    private static AxisAlignedBB outline;
    private static PortalRay mining;
    private static Aim miningAim;
    private static int sentTick;
    private static int stage = -1;
    private static RenderBlocks cracks;
    private static long nextWarning;
    private static long nextHighlightWarning;

    private PortalTargeting() {}

    public record TargetView(PortalRay ray, MovingObjectPosition hit, IBlockAccess blocks, boolean live) {}

    public static boolean current(PortalRay path) {
        var player = Minecraft.getMinecraft().thePlayer;
        if (path == null || player == null || !PortalConfig.useThroughPortals || !PortalConfig.renderPortals)
            return false;
        int depth = 0;
        for (var ray = path; ray != null; ray = ray.parent()) {
            var face = ray.face();
            if (++depth > PortalConfig.maxDepth || ClientPortals.face(
                face.group()
                    .id(),
                face.role()) != face
                || !face.group()
                    .visibleTo(player.getUniqueID())
                || !ray.usable()) return false;
            if (ray.parent() == null && !face.portal()
                .dimension()
                .equals(Integer.toString(player.dimension))) return false;
        }
        return true;
    }

    private static void clearSelection() {
        opening = null;
        selection = null;
        entranceRay = null;
        traceEye = null;
        traceLook = null;
        target = null;
        inspected = false;
        alternate = null;
        outline = null;
        aim = null;
        face = null;
    }

    public static void clear() {
        travel(null);
    }

    public static void travel(TravelMessage message) {
        clearSelection();
        PortalTargets.clear();
        PortalUseFeedback.clear();
        PortalInspection.clear();
        var player = Minecraft.getMinecraft().thePlayer;
        boolean carry = message != null && message.seamless() && message.window() != 0 && player != null;
        if (!carry || !PortalMenuView.travel(player, message)) {
            PortalMenuView.clear();
            PortalTileView.clear();
        }
        if (carry && message.widgetSession() != 0)
            PortalTileView.carryWidgets(player, message.window(), message.widgetSession());
        mining = null;
        miningAim = null;
        stage = -1;
        cracks = null;
    }

    public static void pick(float partialTicks) {
        var mc = Minecraft.getMinecraft();
        if (RenderViews.isRenderingPortalView() || PortalTargets.current(mc.thePlayer) != null) return;
        var player = mc.thePlayer;
        clearSelection();
        if (player == null || mc.theWorld == null
            || mc.playerController == null
            || mc.renderViewEntity != player
            || PortalRay.editing(player)) return;
        var eye = PortalRay.point(player.getPosition(partialTicks));
        double blocks = Math.min(16, mc.playerController.getBlockReachDistance());
        double entities = PortalRay.entityReach(blocks, mc.playerController.extendedReach());
        var faces = ClientPortals.nearby(player.dimension, eye, Math.max(blocks, entities));
        if (faces.isEmpty()) return;
        var look = PortalRay.point(player.getLook(partialTicks));
        var ray = PortalRay.castFromPlayer(player, faces, eye, look, blocks, entities);
        if (ray == null) return;
        if (ray.obscuredBy(eye, mc.objectMouseOver)) return;
        boolean liquids = PortalRay.picksLiquid(player) && !mc.gameSettings.keyBindAttack.getIsKeyPressed();
        if (liquids) {
            var fluid = mc.theWorld.rayTraceBlocks(PortalRay.vector(eye), PortalRay.vector(ray.entrance()), true);
            if (ray.obscuredBy(eye, fluid)) {
                mc.objectMouseOver = fluid;
                mc.pointedEntity = null;
                return;
            }
        }
        opening = new MovingObjectPosition(0, 0, 0, -1, PortalRay.vector(ray.entrance()), false);
        mc.objectMouseOver = opening;
        mc.pointedEntity = null;
        if (!PortalConfig.useThroughPortals || !PortalConfig.renderPortals || !ray.usable()) return;
        try {
            entranceRay = ray;
            traceEye = eye;
            traceLook = look;
            tracedLiquids = liquids;
            tracePartial = partialTicks;
            target = pickDestination(mc, ray, liquids, 1);
            if (target == null) return;
            selection = target.ray();
            face = selection.face()
                .portal()
                .id();
            var hit = target.hit();
            aim = Aim.at(player.inventory.currentItem, hit);
            // Only draw block selection outlines; vanilla never draws hitboxes around aimed entities.
            outline = hit.entityHit != null ? null : bounds(target.blocks(), hit.blockX, hit.blockY, hit.blockZ);
        } catch (RuntimeException | LinkageError failure) {
            // A modded collision shape may require unavailable client data. Keep the entrance occluded.
            entranceRay = null;
            target = null;
            face = null;
            aim = null;
            outline = null;
            warnSelection(failure);
        }
    }

    private static void warnSelection(Throwable failure) {
        long now = System.nanoTime();
        if (nextWarning == 0 || now - nextWarning >= 0) {
            nextWarning = now + 10_000_000_000L;
            ImmersivePortals.LOG.warn("Unable to select a target through a portal", failure);
        }
    }

    /**
     * Inspection can include liquid surfaces even when the held item cannot target them.
     */
    public static TargetView inspect(boolean liquids) {
        if (!intercepts()) {
            var scope = PortalTargets.current(Minecraft.getMinecraft().thePlayer);
            var view = liquids == tracedLiquids ? target : alternate;
            return scope != null && view != null && scope.ray() == view.ray() && scope.world() == view.blocks() ? view
                : null;
        }
        if (!current(entranceRay)) return null;
        if (liquids == tracedLiquids) return target != null && current(target.ray()) ? target : null;
        if (inspected)
            return alternate == null || alternate.ray() == null || current(alternate.ray()) ? alternate : null;
        inspected = true;
        var mc = Minecraft.getMinecraft();
        try {
            if (liquids) {
                var eye = traceEye;
                var point = entranceRay.entrance();
                var local = mc.theWorld.rayTraceBlocks(PortalRay.vector(eye), PortalRay.vector(point), true);
                if (entranceRay.obscuredBy(eye, local)) alternate = new TargetView(null, local, mc.theWorld, true);
            }
            if (alternate == null) alternate = pickDestination(mc, entranceRay, liquids, 1);
            return alternate;
        } catch (RuntimeException | LinkageError failure) {
            warnSelection(failure);
            return null;
        }
    }

    public static PortalContext context(TargetView view) {
        if (view == null || view != target && view != alternate
            || !(view.blocks() instanceof World world)
            || !current(view.ray())
            || traceEye == null
            || traceLook == null) return null;
        var hit = view.hit();
        var tile = hit.entityHit == null && world.blockExists(hit.blockX, hit.blockY, hit.blockZ)
            ? world.getTileEntity(hit.blockX, hit.blockY, hit.blockZ)
            : null;
        return PortalContext
            .project(Minecraft.getMinecraft().thePlayer, world, view.ray(), hit, tile, traceEye, traceLook);
    }

    public static float partialTicks() {
        return tracePartial;
    }

    private static TargetView pickDestination(Minecraft mc, PortalRay ray, boolean liquids, int depth) {
        var player = mc.thePlayer;
        int dimension = ray.dimension();
        var next = ray.continuation(player, ClientPortals.nearby(dimension, ray.start(), ray.reach()));
        if (next != null) ray = next.parent();
        var terrain = ClientPortals.terrain();
        var from = ray.start();
        if (from.distanceSquaredTo(ray.end()) < 1e-14) return null;
        MovingObjectPosition block = null;
        World access = null;
        // A reach can straddle the client's tracking edge. Trace each continuous run and never pick through a gap.
        for (;;) {
            var world = terrain.loadedWorld(
                mc,
                dimension,
                MathHelper.floor_double(from.x()),
                MathHelper.floor_double(from.y()),
                MathHelper.floor_double(from.z()));
            if (world == null || world == access) {
                if (access == null) return null;
                next = null;
                ray = new PortalRay(
                    ray.face(),
                    ray.entrance(),
                    ray.start(),
                    from,
                    ray.blocks(),
                    ray.entities(),
                    ray.parent());
                break;
            }
            access = world;
            double cut = LoadedRay.loaded(access, from, ray.end());
            if (cut <= 0) return null;
            var end = cut >= 1 ? ray.end() : from.lerp(ray.end(), Math.max(0, cut - 1e-7));
            if (end.distanceSquaredTo(from) > 1e-16) {
                var segment = from == ray.start() && end == ray.end() ? ray
                    : new PortalRay(ray.face(), ray.entrance(), from, end, ray.blocks(), ray.entities(), ray.parent());
                boolean atExit = from == ray.start();
                block = access == mc.theWorld ? segment.traceBlocks(access, liquids, atExit)
                    : traceBlocks(access, segment, liquids, atExit);
            }
            if (block != null || cut >= 1) break;
            from = from.lerp(ray.end(), Math.min(1, cut + 1e-7));
        }
        boolean live = access == mc.theWorld;
        var hit = ray.pick(
            player,
            actors(mc, ray),
            block,
            entity -> ActorMotion.retired(entity) ? null
                : ActorMotion.bounds(entity, entity.boundingBox, tracePartial));
        if (next != null && hit == null && block == null) {
            return next.usable() && depth < PortalConfig.maxDepth ? pickDestination(mc, next, liquids, depth + 1)
                : null;
        }
        if (hit == null) return null;
        if (hit.entityHit != null) {
            live = dimension == player.dimension
                && mc.theWorld.getEntityByID(hit.entityHit.getEntityId()) == hit.entityHit;
            access = hit.entityHit.worldObj;
        }
        return new TargetView(ray, hit, access, live);
    }

    private static Iterable<?> actors(Minecraft mc, PortalRay ray) {
        if (!PortalConfig.renderEntities || ray.entities() <= 0) return List.of();
        var streamed = ClientPortals.terrain()
            .entities(ray.dimension());
        if (mc.thePlayer.dimension != ray.dimension()) return streamed;
        // A live chunk may still be outside vanilla's entity tracking radius.
        var candidates = new ArrayList<Object>(PortalRay.candidates(mc.theWorld, mc.thePlayer, ray.start(), ray.end()));
        for (var actor : streamed) {
            if (mc.theWorld.getEntityByID(actor.getEntityId()) == null) candidates.add(actor);
        }
        return candidates;
    }

    /**
     * Traces blocks through the destination snapshot using the same selection bounds as
     * live worlds, including stairs and multipart hitboxes.
     */
    private static MovingObjectPosition traceBlocks(IBlockAccess access, PortalRay ray, boolean liquids,
        boolean atExit) {
        if (access instanceof RemoteBlocks world) {
            try {
                return ray.traceBlocks(world, liquids, atExit);
            } catch (RuntimeException | LinkageError unsupported) {
                // Some blocks require a live client chunk or a tile field omitted from their description packet.
            }
        }
        var a = PortalRay.vector(ray.start());
        var b = PortalRay.vector(ray.end());
        int minX = MathHelper.floor_double(Math.min(a.xCoord, b.xCoord));
        int maxX = MathHelper.floor_double(Math.max(a.xCoord, b.xCoord));
        int minY = Math.max(0, MathHelper.floor_double(Math.min(a.yCoord, b.yCoord)));
        int maxY = Math.min(255, MathHelper.floor_double(Math.max(a.yCoord, b.yCoord)));
        int minZ = MathHelper.floor_double(Math.min(a.zCoord, b.zCoord));
        int maxZ = MathHelper.floor_double(Math.max(a.zCoord, b.zCoord));
        int firstX = MathHelper.floor_double(a.xCoord);
        int firstY = MathHelper.floor_double(a.yCoord);
        int firstZ = MathHelper.floor_double(a.zCoord);
        MovingObjectPosition best = null;
        for (int x = minX; x <= maxX; x++) {
            for (int y = minY; y <= maxY; y++) {
                for (int z = minZ; z <= maxZ; z++) {
                    if (access.isAirBlock(x, y, z)) continue;
                    var block = access.getBlock(x, y, z);
                    if (!block.canCollideCheck(access.getBlockMetadata(x, y, z), liquids)) continue;
                    var start = x == firstX && y == firstY && z == firstZ ? ray.blockStart() : a;
                    var hit = bounds(access, x, y, z).calculateIntercept(start, b);
                    if (hit != null
                        && (best == null || a.squareDistanceTo(hit.hitVec) < a.squareDistanceTo(best.hitVec)))
                        best = new MovingObjectPosition(x, y, z, hit.sideHit, hit.hitVec);
                }
            }
        }
        return best;
    }

    private static AxisAlignedBB bounds(IBlockAccess access, int x, int y, int z) {
        Block block = access.getBlock(x, y, z);
        try {
            return BlockBounds.at(access, block, x, y, z);
        } catch (RuntimeException | LinkageError unsupported) {
            // Some multipart blocks require a real client tile for their selection shape.
            return AxisAlignedBB.getBoundingBox(x, y, z, x + 1, y + 1, z + 1);
        }
    }

    private static boolean sameMiningTarget() {
        return miningAim != null && miningAim.equals(aim) && selection != null && selection.samePath(mining);
    }

    public static void damage(UUID id, int x, int y, int z, int next) {
        /*
         * Coordinate-only replies from older servers cannot identify a multipart selection.
         */
        if (aim == null || aim.part() != -1 || aim.x() != x || aim.y() != y || aim.z() != z) return;
        damage(id, aim, next);
    }

    public static void damage(UUID id, Aim selected, int next) {
        if (!id.equals(face) || !sameMiningTarget()
            || !miningAim.equals(selected)
            || !current(mining)
            || Minecraft.getMinecraft().thePlayer.inventory.currentItem != selected.slot()) return;
        stage = next >= 0 && next <= 9 ? next : -1;
    }

    private static void drawDamage(Minecraft mc, Vec3D eye) {
        if (stage < 0 || !sameMiningTarget()) return;
        if (cracks == null) cracks = new RenderBlocks();
        var icon = mc.getTextureMapBlocks()
            .getAtlasSprite("destroy_stage_" + stage);
        mc.getTextureManager()
            .bindTexture(TextureMap.locationBlocksTexture);
        GL11.glEnable(GL11.GL_TEXTURE_2D);
        GL11.glEnable(GL11.GL_BLEND);
        OpenGlHelper.glBlendFunc(GL11.GL_DST_COLOR, GL11.GL_SRC_COLOR, GL11.GL_ONE, GL11.GL_ZERO);
        GL11.glEnable(GL11.GL_POLYGON_OFFSET_FILL);
        GL11.glPolygonOffset(-3, -3);
        double x = aim.x() - eye.x(), y = aim.y() - eye.y(), z = aim.z() - eye.z();
        cracks.setRenderBounds(
            outline.minX - aim.x(),
            outline.minY - aim.y(),
            outline.minZ - aim.z(),
            outline.maxX - aim.x(),
            outline.maxY - aim.y(),
            outline.maxZ - aim.z());
        var tessellator = Tessellator.instance;
        tessellator.startDrawingQuads();
        try {
            tessellator.setBrightness(0xF000F0);
            tessellator.setColorRGBA_F(1, 1, 1, 0.5f);
            cracks.renderFaceXNeg(Blocks.stone, x, y, z, icon);
            cracks.renderFaceXPos(Blocks.stone, x, y, z, icon);
            cracks.renderFaceYNeg(Blocks.stone, x, y, z, icon);
            cracks.renderFaceYPos(Blocks.stone, x, y, z, icon);
            cracks.renderFaceZNeg(Blocks.stone, x, y, z, icon);
            cracks.renderFaceZPos(Blocks.stone, x, y, z, icon);
        } finally {
            tessellator.draw();
        }
    }

    /**
     * Two-sided cylinders share a render pass. Input and mining packets still identify the actual facing side.
     */
    private static boolean shows(PortalSnapshot view, PortalFace face) {
        if (view.id()
            .equals(
                face.portal()
                    .id()))
            return true;
        if (!view.drawsBothSides() || !face.group()
            .twoSided()) return false;
        return switch (face.role()) {
            case BACKFACE -> view.id()
                .equals(
                    face.group()
                        .id());
            case REVERSE_BACKFACE -> view.id()
                .equals(
                    PortalGroupLayout.memberId(
                        face.group()
                            .id(),
                        GroupRole.REVERSE));
            default -> false;
        };
    }

    private static boolean selected(ViewPlanner.Node view) {
        var ray = selection;
        for (var node = view; node != null; node = node.parent()) {
            if (ray == null || !shows(node.portal(), ray.face())) return false;
            ray = ray.parent();
        }
        return ray == null;
    }

    public static void drawOutline(ViewPlanner.Node view, Vec3D eye) {
        var mc = Minecraft.getMinecraft();
        if (outline == null || !selected(view)
            || mc.gameSettings.hideGUI
            || mc.currentScreen != null
            || !current(selection)) return;
        GL11.glPushAttrib(
            GL11.GL_ENABLE_BIT | GL11.GL_LINE_BIT
                | GL11.GL_CURRENT_BIT
                | GL11.GL_COLOR_BUFFER_BIT
                | GL11.GL_TEXTURE_BIT
                | GL11.GL_POLYGON_BIT);
        try {
            boolean handled = highlight(mc, eye);
            drawDamage(mc, eye);
            if (handled) return;
            GL11.glDisable(GL11.GL_TEXTURE_2D);
            GL11.glDisable(GL11.GL_ALPHA_TEST);
            GL11.glDisable(GL11.GL_FOG);
            GL11.glEnable(GL11.GL_BLEND);
            GL11.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA);
            GL11.glLineWidth(2);
            GL11.glColor4f(0, 0, 0, 0.65f);
            RenderGlobal.drawOutlinedBoundingBox(
                outline.expand(0.002, 0.002, 0.002)
                    .getOffsetBoundingBox(-eye.x(), -eye.y(), -eye.z()),
                -1);
        } finally {
            GL11.glPopAttrib();
        }
    }

    private static boolean highlight(Minecraft mc, Vec3D camera) {
        try {
            var context = context(target);
            if (context == null || aim.side() < 0 || aim.side() > 5) return false;
            try (var state = PortalRenderState.preservePass();
                var tessellator = new PortalTessellatorState(Tessellator.instance);
                var access = PortalRenderAccess.enter(context.world())) {
                if (!tessellator.prepare()) return false;
                /*
                 * Listeners subtract player position after camera offsets have been applied.
                 */
                var offset = context.eye()
                    .sub(camera);
                GL11.glTranslated(offset.x(), offset.y(), offset.z());
                GL11.glDisable(GL11.GL_ALPHA_TEST);
                return PortalTargets.invoke(context, () -> {
                    var player = PortalTargets.viewer();
                    boolean canceled = ForgeHooksClient.onDrawBlockHighlight(
                        mc.renderGlobal,
                        player,
                        mc.objectMouseOver,
                        0,
                        player.getHeldItem(),
                        tracePartial);
                    if (Mods.wailaTargets()) decorate(target);
                    return canceled;
                });
            }
        } catch (RuntimeException | LinkageError failure) {
            long now = System.nanoTime();
            if (nextHighlightWarning == 0 || now - nextHighlightWarning >= 0) {
                nextHighlightWarning = now + 10_000_000_000L;
                ImmersivePortals.LOG.warn("Unable to draw a mod highlight inside a portal", failure);
            }
            return false;
        }
    }

    @Optional.Method(modid = Mods.Id.WAILA)
    private static void decorate(TargetView view) {
        PortalWaila.decorate(view);
    }

    public static boolean intercepts() {
        var mc = Minecraft.getMinecraft();
        return opening != null && opening == mc.objectMouseOver
            && mc.thePlayer != null
            && mc.renderViewEntity == mc.thePlayer
            && !PortalRay.editing(mc.thePlayer);
    }

    public static boolean hasTarget() {
        return aim != null && current(selection)
            && Minecraft.getMinecraft().thePlayer.inventory.currentItem == aim.slot();
    }

    public static boolean feeding() {
        return target != null && target.hit().entityHit != null
            && PortalRay.feeding(Minecraft.getMinecraft().thePlayer, target.hit().entityHit);
    }

    public static boolean storage() {
        return aim != null && aim.y() >= 0
            && target != null
            && StorageInteractions.storage(
                target.blocks()
                    .getBlock(aim.x(), aim.y(), aim.z()));
    }

    public static void click(Action action) {
        var mc = Minecraft.getMinecraft();
        var player = mc.thePlayer;
        if (action == Action.PICK || action == Action.ATTACK || action == Action.MINE && mining == null)
            PortalUseFeedback.clear();
        if (action == Action.PICK) {
            stop();
            if (!intercepts()) return;
            int slot = player.inventory.currentItem;
            /*
             * Picking ignores liquids even if the held item is currently targeting a nearer fluid surface.
             */
            var picked = inspect(false);
            if (picked == null || !current(picked.ray())
                || !intercepts()
                || mc.thePlayer != player
                || player.inventory.currentItem != slot) return;
            var surface = picked.ray()
                .face()
                .portal()
                .id();
            PortalNetwork.sendToServer(new UseMessage(surface, action, Aim.at(slot, picked.hit())));
            return;
        }
        if (!hasTarget() || action == Action.MINE && aim.y() == -1) {
            stop();
            return;
        }
        if (action == Action.MINE && mining != null && sentTick == player.ticksExisted) return;
        if ((action == Action.ATTACK || action == Action.MINE && mining == null) && aim.y() >= 0
            && player.isSneaking()
            && Mods.enderMenus()
            && ConduitMenu.tool(
                player,
                target.blocks()
                    .getBlock(aim.x(), aim.y(), aim.z()))) {
            PortalTileView.request(player, selection, aim, context(target));
        }
        if (action == Action.USE) {
            var context = aim.y() < 0 ? null : context(target);
            PortalMenuView.request(player, target.live() ? selection : null, aim, context);
            PortalTileView.request(player, selection, aim, context);
            if (player.getHeldItem() == null && !player.isSneaking()
                && aim.y() >= 0
                && !target.live()
                && MachineMenus.supported(
                    target.blocks()
                        .getBlock(aim.x(), aim.y(), aim.z()))) {
                action = Action.USE_MACHINE;
            }
        }
        if ((action == Action.ATTACK || action == Action.MINE) && aim.y() >= 0) {
            if (!sameMiningTarget()) stage = -1;
            mining = selection;
            miningAim = aim;
            sentTick = player.ticksExisted;
        } else stop();
        if (action == Action.USE || action == Action.USE_MACHINE)
            PortalUseFeedback.request(face, action, aim, selection, target.hit().entityHit);
        else {
            PortalNetwork.sendToServer(new UseMessage(face, action, aim));
            player.swingItem();
        }
    }

    public static void stop() {
        if (mining == null) return;
        if (Minecraft.getMinecraft()
            .getNetHandler() != null)
            PortalNetwork.sendToServer(
                new UseMessage(
                    mining.face()
                        .portal()
                        .id(),
                    Action.STOP,
                    null));
        mining = null;
        miningAim = null;
        stage = -1;
    }
}
