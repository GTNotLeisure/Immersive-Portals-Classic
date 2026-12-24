package dev.immersiveportals.classic.editor;

import static dev.immersiveportals.classic.editor.EditorStyle.GOLD;
import static dev.immersiveportals.classic.editor.EditorStyle.MINT;
import static dev.immersiveportals.classic.editor.EditorStyle.RED;
import static dev.immersiveportals.classic.editor.EditorStyle.text;
import static dev.immersiveportals.classic.editor.PortalReport.number;

import java.util.Arrays;

import net.minecraft.client.Minecraft;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.util.MovingObjectPosition;
import net.minecraftforge.common.util.ForgeDirection;

import cpw.mods.fml.relauncher.Side;
import cpw.mods.fml.relauncher.SideOnly;
import dev.immersiveportals.classic.api.PortalFace;
import dev.immersiveportals.classic.client.ClientPortals;
import dev.immersiveportals.classic.core.geom.Shape2D;
import dev.immersiveportals.classic.core.portal.GroupRole;
import dev.immersiveportals.classic.core.portal.PortalFlags;
import dev.immersiveportals.classic.core.portal.PortalSpecCodec;
import dev.immersiveportals.classic.editor.WandGeometry.Cursor;
import dev.immersiveportals.classic.editor.WandGeometry.Handle;
import dev.immersiveportals.classic.editor.WandGeometry.Opening;
import dev.immersiveportals.classic.editor.WandState.Mode;

@SideOnly(Side.CLIENT)
public record WandPreview(WandState state, PortalFace target, Cursor cursor, Opening preview, Handle handle,
    String warningKey) {

    private static final int[] POINTS = { 0xfffb00ff, 0xffe63262, 0xfffcef60, 0xffaeff57, 0xff57ffd2, 0xffbdb3ff };
    private static final int FIRST = 0xfffc9003;
    private static final int SECOND = 0xff60f2fc;
    private static final int CIRCLE = 0xff03fce3;
    private static final int CURSOR = 0xff03fcfc;

    private static byte[] lastOutline;
    private static Shape2D lastShape;

    private static WandPreview placement(EntityPlayer player, WandState state, PortalAnchor anchor, Cursor cursor) {
        var selection = state.selection();
        var move = state.move();
        var entry = state.entry();
        PortalFace face = null;
        String warning = null;
        if (entry != null) {
            if (PortalAnchor.coincident(entry.dimension(), entry.center(), anchor.dimension(), anchor.center()))
                warning = "space.overlap";
        } else if (selection != null) {
            face = ClientPortals.face(selection.id(), selection.role());
            if (face != null && !selection.matches(face)) {
                warning = "grid.lost";
                face = null;
            } else if (face != null && anchor.overlapsCopy(face)) warning = "space.overlap";
        } else if (move != null) {
            face = ClientPortals.face(move.id(), GroupRole.PRIMARY);
            if (face != null) {
                var group = face.group();
                if (EditorMessage.version(group) != move.version()) {
                    warning = "grid.lost";
                    face = null;
                } else {
                    var spec = group.primary();
                    int opposite = move.exit() ? group.dimension() : Integer.parseInt(spec.targetDimension());
                    var point = move.exit() ? spec.origin() : spec.exitOrigin();
                    if (PortalAnchor.coincident(anchor.dimension(), anchor.center(), opposite, point))
                        warning = "space.overlap";
                    if (move.exit()) face = ClientPortals.face(move.id(), GroupRole.REVERSE);
                }
            }
        }
        if (cursor != null && !cursor.visible()) warning = "grid.blocked";
        return new WandPreview(state, null, cursor, carried(player, state, anchor, face), null, warning);
    }

    private static Opening carried(EntityPlayer player, WandState state, PortalAnchor anchor, PortalFace face) {
        if (face != null) return Opening.at(
            anchor.frame(),
            face.portal()
                .shape());
        if (state.selection() != null || state.move() != null) {

            // A carried outline contains no owner, teleport target, permissions or executable edit.
            var encoded = state.previewBytes(player.getHeldItem());
            if (!Arrays.equals(encoded, lastOutline)) {
                lastOutline = encoded.clone();
                lastShape = PortalSpecCodec.decodePreview(encoded);
            }
            if (lastShape != null && lastShape.bounds()
                .width() == state.previewWidth()
                && lastShape.bounds()
                    .height() == state.previewHeight())
                return Opening.at(anchor.frame(), lastShape);
        }
        return new Opening(anchor.frame(), state.previewWidth(), state.previewHeight());
    }

    public static WandPreview capture(Minecraft mc) {
        return capture(mc, EditorHud.current(mc.thePlayer.getHeldItem()));
    }

    public static WandPreview capture(Minecraft mc, WandState state) {
        var player = mc.thePlayer;
        if (state.move() != null || state.mode() == Mode.QUICK) {
            var target = state.pending() ? null : select(player, state);
            boolean air = mc.objectMouseOver == null
                || mc.objectMouseOver.typeOfHit != MovingObjectPosition.MovingObjectType.BLOCK;
            if (!state.pending()
                && EditorHud.targetsDoor(player, player.getHeldItem(), target, air, player.isSneaking()))
                return new WandPreview(state, null, null, null, null, null);
            if (target != null) return new WandPreview(state, target, null, WandGeometry.opening(target), null, null);
            return placement(player, state, quick(player, state, mc.objectMouseOver), null);
        }
        if (state.mode() == Mode.MANUAL) return manual(player, state);
        if (state.mode() == Mode.COPY && state.pending()) {
            var cursor = WandGeometry.cursor(player, state);
            var anchor = WandGeometry.paste(player, state, cursor, EditorHud.placementTransform());
            return placement(player, state, anchor, cursor);
        }
        var target = select(player, state);
        if (target == null) return new WandPreview(state, null, null, null, null, state.pending() ? "grid.lost" : null);
        Opening source = WandGeometry.opening(target);
        var group = target.group();
        if (group.attached()) return new WandPreview(state, target, null, source, null, "ui.managed");
        var spec = group.primary();
        if (spec.hasFlag(PortalFlags.FRAME_BOUND))
            return new WandPreview(state, target, null, source, null, "ui.boundHint");
        if (spec.hasFlag(PortalFlags.MIRROR)) return new WandPreview(state, target, null, source, null, "error.mirror");
        if (state.mode() == Mode.COPY) return new WandPreview(state, target, null, source, null, null);
        if (!state.pending()) return new WandPreview(
            state,
            target,
            null,
            source,
            WandGeometry.handle(player, target, EditorHud.moveOnly()),
            null);
        var selection = state.selection();
        var handle = new Handle(selection.u(), selection.v(), selection.grip());
        var dragged = WandGeometry.drag(player, source, state);
        return new WandPreview(
            state,
            target,
            null,
            dragged,
            handle,
            !WandGeometry.validResize(target, dragged) ? "grid.invalid" : null);
    }

    private static PortalFace select(EntityPlayer player, WandState state) {
        var nearby = ClientPortals.nearby(player.dimension, PortalAnchor.eye(player), PortalAnchor.RANGE);
        if (state.selection() == null) return PortalAnchor.select(player, nearby, false);
        for (var face : nearby) if (state.selection()
            .matches(face)) return face;
        return null;
    }

    private static PortalAnchor quick(EntityPlayer player, WandState state, MovingObjectPosition hit) {
        PortalAnchor anchor;
        if (hit != null && hit.typeOfHit == MovingObjectPosition.MovingObjectType.BLOCK) {
            anchor = PortalAnchor.onBlock(
                player,
                hit.blockX,
                hit.blockY,
                hit.blockZ,
                ForgeDirection.getOrientation(hit.sideHit),
                state.previewHeight(),
                state.flat(),
                0,
                state.activeGrid());
        } else {
            anchor = PortalAnchor.inFront(player, state.previewHeight(), 3, state.flat(), 0, state.activeGrid());
        }
        return EditorHud.placementTransform()
            .apply(anchor);
    }

    private static WandPreview manual(EntityPlayer player, WandState state) {
        var marks = state.marks();
        int n = marks.size();
        if (n % 3 != 0 && marks.get(n - 1)
            .dimension() != player.dimension) {
            return new WandPreview(state, null, null, null, null, "grid.dimension");
        }
        var cursor = WandGeometry.cursor(player, state);
        String warning = cursor.visible() ? null : "grid.blocked";
        Opening opening = null;
        if (n % 3 == 2) {
            opening = WandGeometry.opening(
                marks.get(n - 2)
                    .point(),
                marks.get(n - 1)
                    .point(),
                cursor.point());
            if (!opening.valid()) warning = "grid.invalid";
            else if (n == 5 && warning == null
                && marks.get(0)
                    .dimension() == player.dimension) {
                        var entry = WandGeometry.opening(marks, 0);
                        if (PortalAnchor.coincident(
                            marks.get(0)
                                .dimension(),
                            entry.frame()
                                .origin(),
                            player.dimension,
                            opening.frame()
                                .origin()))
                            warning = "space.overlap";
                    }
        } else if (n % 3 == 1) {
            double w = cursor.point()
                .distanceTo(
                    marks.get(n - 1)
                        .point());
            if (w < PortalEdit.MIN_SIZE || w > 64) warning = "grid.invalid";
            if (n == 4) {
                var entry = WandGeometry.opening(marks, 0);
                double scale = w / entry.width();
                if (scale < 0.0625 || scale > 16 || entry.height() * scale > 64 || entry.height() * scale < 0.25) {
                    warning = "grid.invalid";
                }
            }
        }
        return new WandPreview(state, null, cursor, opening, null, warning);
    }

    public boolean warning() {
        return warningKey != null;
    }

    public String prompt() {
        if (warning()) return text(warningKey);
        if (state.move() != null) return text("hud.place");
        return switch (state.mode()) {
            case QUICK -> text(
                preview == null ? "hud.tune"
                    : target != null ? "hud.edit" : state.pending() ? "hud.place" : "hud.start");
            case MANUAL -> text(
                "grid.point" + state.marks()
                    .size());
            case COPY -> text(state.pending() ? "grid.paste" : target == null ? "grid.select" : "grid.pickCopy");
            case DRAG -> {
                if (target == null) yield text("grid.select");
                if (state.pending()) yield text("grid.confirm");
                if (handle.u() == 0 && handle.v() == 0) yield text("grid.center");
                yield text(handle.u() == 0 || handle.v() == 0 ? "grid.edge" : "grid.corner");
            }
        };
    }

    public String dimensions() {
        if (target != null && state.mode() != Mode.DRAG) {
            return text(
                "hud.route",
                target.portal()
                    .dimension(),
                target.portal()
                    .targetDimension(),
                number(
                    target.portal()
                        .warp()
                        .scale()));
        }
        if (state.mode() == Mode.MANUAL && cursor != null && state.move() == null) {
            int n = state.marks()
                .size();
            if (n % 3 == 0) return PortalReport.point(cursor.point());
            double w = preview != null ? preview.width()
                : state.marks()
                    .get(n - 1)
                    .point()
                    .distanceTo(cursor.point());
            if (n >= 4) {
                var entry = WandGeometry.opening(state.marks(), 0);
                double ratio = w / entry.width();
                return text("grid.dimensions", number(w), number(entry.height() * ratio), number(ratio));
            }
            if (preview == null) return text("grid.width", number(w));
        }
        if (preview != null) {
            return text("wand.size", number(preview.width()), number(preview.height()));
        }
        return text("grid.scroll");
    }

    public boolean ignoresBlocks() {
        return state.entry() != null || state.move() != null
            || state.marks()
                .size() >= 3
            || state.mode() == Mode.COPY && state.pending();
    }

    public void render(EntityPlayer player, WandGrid grid, PlacementSpace space) {
        boolean invalid = warning() || space != null && !space.clear() && !ignoresBlocks();
        var mode = state.move() == null ? state.mode() : Mode.QUICK;
        int n = state.marks()
            .size();
        int color = invalid ? RED : switch (mode) {
            case QUICK -> state.pending() ? GOLD : MINT;
            case MANUAL -> n < 3 ? FIRST : SECOND;
            case DRAG -> 0xffec03fc;
            case COPY -> state.pending() ? 0xff00ffff : 0xff52ff92;
        };
        int outer = invalid ? 0 : switch (mode) {
            case DRAG -> 0xfffca903;
            case COPY -> state.pending() ? 0xffdc4bff : 0xfffc933d;
            default -> 0;
        };
        renderDraft(state, player.dimension, grid);
        if (mode == Mode.DRAG && target != null && state.selection() != null) {
            grid.contour(WandGeometry.opening(target), EditorStyle.MUTED);
        }
        if (preview != null && preview.valid()) {
            grid.opening(preview, color, target == null || state.selection() != null, mode == Mode.MANUAL, outer);
            if (target == null && (mode == Mode.QUICK || mode == Mode.COPY)
                && !(state.pending() && EditorHud.gizmoMode() == EditorHud.GizmoMode.SCALE)) {
                grid.gizmo(preview);
            }
            if (space != null) grid.volume(preview, space, color);
            if (handle != null) grid.handles(preview, handle, state.pending(), state.drag());
        }
        if (cursor == null) return;
        if (n == 5) grid.circle(cursor.surface(), WandGeometry.exitHeight(state.marks()), CIRCLE);
        else grid.patch(cursor.surface(), cursor.point());
        if (n % 3 != 0) grid.segment(
            state.marks()
                .get(n - n % 3)
                .point(),
            cursor.point(),
            color);
        grid.cube(cursor.point(), invalid ? RED : mode == Mode.MANUAL ? POINTS[n] : CURSOR);
    }

    /**
     * A remote pass can display saved anchors without tracing a cursor in the wrong world.
     */
    public static boolean hasDraft(WandState state, int dimension) {
        if (state.entry() != null) return state.entry()
            .dimension() == dimension;
        for (var mark : state.marks()) if (mark.dimension() == dimension) return true;
        return false;
    }

    public static void renderDraft(WandState state, int dimension, WandGrid grid) {
        if (state.entry() != null && state.entry()
            .dimension() == dimension) {
            grid.opening(
                new Opening(
                    state.entry()
                        .frame(),
                    state.width(),
                    state.height()),
                MINT,
                true);
        }
        var marks = state.marks();
        int n = marks.size();
        if (n == 0) return;
        if (n >= 3 && marks.get(0)
            .dimension() == dimension) {
            var first = WandGeometry.opening(marks, 0);
            if (first.valid()) grid.opening(first, FIRST, true, true);
        }
        if (n % 3 == 2 && marks.get(n - 1)
            .dimension() == dimension) {
            grid.segment(
                marks.get(n - 2)
                    .point(),
                marks.get(n - 1)
                    .point(),
                n < 3 ? FIRST : SECOND);
        }
        for (int i = 0; i < n; i++) {
            var mark = marks.get(i);
            if (mark.dimension() == dimension) grid.cube(mark.point(), POINTS[i]);
        }
    }
}
