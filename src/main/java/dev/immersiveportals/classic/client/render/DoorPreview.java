package dev.immersiveportals.classic.client.render;

import static dev.immersiveportals.classic.client.render.PortalNoise.smooth;

import java.nio.FloatBuffer;
import java.util.List;

import net.minecraft.client.Minecraft;
import net.minecraft.world.EnumSkyBlock;

import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;

import dev.immersiveportals.classic.client.ClientPortals;
import dev.immersiveportals.classic.client.render.PreviewShell.Edge;
import dev.immersiveportals.classic.client.render.PreviewShell.Tile;
import dev.immersiveportals.classic.core.geom.FramelessShape;
import dev.immersiveportals.classic.core.math.Vec3D;
import dev.immersiveportals.classic.editor.EditorStyle;
import dev.immersiveportals.classic.editor.PlacementPreview;
import dev.immersiveportals.classic.editor.PlacementSpace;
import dev.immersiveportals.classic.editor.WandGeometry.Opening;
import dev.immersiveportals.classic.editor.WandGrid;
import dev.immersiveportals.classic.frameless.DoorSettings;
import dev.immersiveportals.classic.frameless.DoorSite;
import dev.immersiveportals.classic.frameless.DoorTool;

public class DoorPreview {

    private static final int ICE = 0x78d6ff;
    private static final int GLINT = 0xe0f8ff;
    private static final int MUTED = 0x96b0c8;

    public record Target(DoorSite site, DoorSettings settings, boolean centered, PlacementSpace space,
        boolean blocked) {

        public String status() {
            if (blocked && space.clear()) return EditorStyle.text(site.horizontal() ? "launcher.support" : "door.wall");
            return PlacementPreview.status(space);
        }
    }

    private final FloatBuffer matrices = BufferUtils.createFloatBuffer(16);
    private Target target;
    private PreviewShell mesh;
    private ObstructionGuide obstacles;
    private Vec3D position;
    private Vec3D eye;
    private double opacity;
    private double lastTime = -1;
    private double seconds;
    private double daylight;
    private double sweep;
    private boolean blocked;

    public void clear() {
        target = null;
        mesh = null;
        obstacles = null;
        opacity = 0;
        lastTime = -1;
    }

    public void render(Minecraft mc, float partialTicks, Target next) {
        render(mc, partialTicks, next, null, mc.thePlayer != null ? mc.thePlayer.dimension : 0);
    }

    public void render(Minecraft mc, float partialTicks, Target next, Vec3D portalEye) {
        render(mc, partialTicks, next, portalEye, mc.thePlayer != null ? mc.thePlayer.dimension : 0);
    }

    public void render(Minecraft mc, float partialTicks, Target next, Vec3D portalEye, int viewDimension) {
        render(mc, partialTicks, next, portalEye, viewDimension, null);
    }

    public void render(Minecraft mc, float partialTicks, Target next, Vec3D portalEye, int viewDimension,
        Vec3D impact) {
        if (next != null && next.site()
            .floating()) {
            if (target != null) clear();
            if (next.site()
                .dimension() == viewDimension) renderFloating(mc, partialTicks, next, portalEye);
            return;
        }
        if (next == null && target == null) return;
        seconds = FormationEffects.time();
        if (lastTime != seconds) {
            // Every view in a frame shares one fade and one interpolation step.
            double dt = lastTime < 0 || lastTime > seconds ? .016 : Math.min(.1, seconds - lastTime);
            lastTime = seconds;
            opacity = Math.max(0, Math.min(1, opacity + (next == null ? -dt : dt) / .220));
            if (next != null) update(next, dt);
        } else if (next != null && target != next) {
            update(next, 0);
        }
        if (opacity <= 0 || target == null) {
            clear();
            return;
        }
        var site = target.site();
        if (site.dimension() != viewDimension) return;
        var viewer = mc.renderViewEntity;
        eye = portalEye != null ? portalEye : PortalCamera.captureEye(viewer, partialTicks, matrices);
        var world = ClientPortals.terrain()
            .loadedWorld(mc, site.dimension(), site.x(), site.y(), site.z());
        if (world == null) return;
        double sky = world.provider.hasNoSky ? 0
            : world.getSunBrightness(partialTicks)
                * world.getSavedLightValue(EnumSkyBlock.Sky, site.x(), site.y(), site.z())
                / 15.0;
        daylight = .55 + .45 * sky;
        sweep = (seconds / 3.2 % 1) * 1.30 - .15;

        try (var guide = portalEye != null ? new WorldGuide(portalEye) : new WorldGuide(viewer, partialTicks)) {
            GL11.glDisable(GL11.GL_FOG);
            drawTiles(guide, false);
            if (obstacles != null) obstacles.fill(guide, seconds, opacity);
            lines(guide, mesh.rim(), .030, blocked ? MUTED : ICE, blocked ? 150 : 215);
            lines(guide, mesh.marker(), .055, blocked ? MUTED : GLINT, blocked ? 170 : 245);
            if (impact != null) displacement(guide, impact);
            if (obstacles != null) obstacles.outline(guide, eye, seconds, opacity);
            if (!blocked) {
                GL11.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE);
                drawTiles(guide, true);
            }
        }
    }

    private void renderFloating(Minecraft mc, float partialTicks, Target next, Vec3D portalEye) {
        var site = next.site();
        var frame = site.frame(next.settings(), next.centered());
        var shape = site.shape(next.settings(), next.centered(), false);
        var opening = Opening.at(frame, shape);
        int grid = DoorTool.grid(mc.thePlayer.getHeldItem());
        int color = next.blocked() || !next.space()
            .clear() ? EditorStyle.RED : ICE;
        try (var guide = portalEye == null ? new WandGrid(mc, partialTicks, grid)
            : new WandGrid(mc, partialTicks, grid, portalEye)) {
            GL11.glDisable(GL11.GL_FOG);
            guide.opening(opening, color, true);
            guide.marker(frame.origin(), color, true);
            var top = frame.origin()
                .addScaled(frame.axisV(), shape.radiusV() * FramelessShape.ADMISSION);
            guide.segment(top.addScaled(frame.axisV(), -.35), top, color);
            guide.marker(top, color, false);
            guide.obstructions(next.space());
        }
    }

    private void displacement(WorldGuide guide, Vec3D impact) {
        var frame = target.site()
            .frame(target.settings(), target.centered());
        var start = impact.addScaled(
            eye.sub(impact)
                .normalized(),
            .04);
        var end = position.add(
            frame.origin()
                .sub(
                    target.site()
                        .base()))
            .addScaled(frame.normal(), Math.copySign(.04, frame.signedDistance(eye)));
        int steps = Math.max(1, Math.min(64, (int) Math.ceil(start.distanceTo(end) * 4)));
        guide.tileColor(0xffc674, 220 * opacity);
        GL11.glBegin(GL11.GL_QUADS);
        try {
            for (int i = 0; i < steps; i++) {
                guide.ribbon(start.lerp(end, (double) i / steps), start.lerp(end, (i + .55) / steps), eye, .025);
            }
            guide.ribbon(start.addScaled(frame.axisU(), -.115), start.addScaled(frame.axisU(), .115), eye, .035);
            guide.ribbon(start.addScaled(frame.axisV(), -.115), start.addScaled(frame.axisV(), .115), eye, .035);
        } finally {
            GL11.glEnd();
        }
    }

    private void update(Target next, double dt) {
        var site = next.site();
        var last = target == null ? null : target.site();
        boolean jump = last == null || last.dimension() != site.dimension()
            || last.face() != site.face()
            || last.up() != site.up()
            || last.mounted() != site.mounted();
        if (jump || target.settings()
            .width()
            != next.settings()
                .width()
            || target.settings()
                .height()
                != next.settings()
                    .height()
            || target.centered() != next.centered()) mesh = PreviewShell.build(site, next.settings(), next.centered());
        var base = site.base();
        double distance = jump ? 0 : position.distanceSquaredTo(base);
        if (jump || distance > 144 || distance < 1e-12) position = base;
        else if (dt > 0) position = position.lerp(base, -Math.expm1(-dt / .045));
        if (target == null || target.space() != next.space() && !target.space()
            .obstructions()
            .equals(
                next.space()
                    .obstructions()))
            obstacles = next.space()
                .obstructions()
                .isEmpty() ? null
                    : new ObstructionGuide(
                        next.space()
                            .obstructions());
        target = next;
        blocked = next.blocked() || !next.space()
            .clear();
    }

    private void drawTiles(WorldGuide guide, boolean glow) {
        guide.tiles(() -> {
            tiles(guide, mesh.shell(), false, glow);
            tiles(guide, mesh.floor(), true, glow);
        });
    }

    private void lines(WorldGuide guide, List<Edge> lines, double width, int rgb, int alpha) {
        guide.tileColor(rgb, alpha * opacity);
        GL11.glBegin(GL11.GL_QUADS);
        for (var edge : lines) guide.ribbon(position.add(edge.from()), position.add(edge.to()), eye, width);
        GL11.glEnd();
    }

    private void tiles(WorldGuide guide, List<Tile> tiles, boolean floor, boolean glow) {
        if (tiles.isEmpty()) return;
        double phase = seconds * (glow ? 14 : 5);
        double half = glow && !floor ? .06875 : .125;
        for (Tile tile : tiles) {
            double order = tile.order();
            if (order > opacity) continue;
            int instant = (int) Math.floor(phase + order);
            double value = PortalNoise.cell(tile.seed(), instant, glow ? 73 : 31);
            if (glow && value >= (floor ? .03 : .012)) continue;
            double fade = opacity == 1 ? 1 : smooth((opacity - order) * 16 + opacity);
            double x = position.x() + tile.point()
                .x();
            double y = position.y() + tile.point()
                .y();
            double z = position.z() + tile.point()
                .z();
            double alpha;
            int tint;
            if (floor) {
                boolean lit = value < (blocked ? .12 : .26);
                tint = glow ? GLINT : blocked ? MUTED : ICE;
                alpha = glow ? 90 : (blocked ? 30 : 46) + (lit ? 52 : 0);
            } else {
                double dx = eye.x() - x, dy = eye.y() - y, dz = eye.z() - z;
                double squared = dx * dx + dy * dy + dz * dz;
                if (squared <= 2.25) continue;
                double range = Math.sqrt(squared);
                double facing = (tile.axis() == 0 ? dx : tile.axis() == 1 ? dy : dz) * tile.sign() / range;
                if (glow) {
                    tint = GLINT;
                    alpha = facing > 0 ? 110 : 40;
                } else {
                    double edge = 1 - Math.abs(facing);
                    double band = 1 - smooth(Math.abs(tile.altitude() - sweep) / .08);
                    boolean lit = value < (blocked ? .12 : .26);
                    tint = blocked ? MUTED : band > .76 ? GLINT : ICE;
                    alpha = (12 + edge * 34 + (lit ? 34 : 0) + 52 * band) * daylight;
                    if (facing < 0) alpha *= .38;
                    if (blocked) alpha *= .60;
                }
                alpha *= smooth((range - 1.5) / 3.5);
            }
            guide.tileColor(tint, alpha * fade);
            ObstructionGuide.quad(guide, x, y, z, tile.axis(), half);
        }
    }
}
