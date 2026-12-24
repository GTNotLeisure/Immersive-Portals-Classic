package dev.immersiveportals.classic.editor;

import java.util.ArrayList;
import java.util.UUID;

import net.minecraft.command.CommandException;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.item.ItemStack;
import net.minecraft.util.MathHelper;
import net.minecraft.world.WorldServer;

import dev.immersiveportals.classic.api.PortalFace;
import dev.immersiveportals.classic.api.PortalGroup;
import dev.immersiveportals.classic.api.PortalRegistry;
import dev.immersiveportals.classic.compat.Protection;
import dev.immersiveportals.classic.core.geom.RectShape;
import dev.immersiveportals.classic.core.math.Vec3D;
import dev.immersiveportals.classic.core.portal.GroupRole;
import dev.immersiveportals.classic.core.portal.PortalFlags;
import dev.immersiveportals.classic.core.portal.PortalSpec;
import dev.immersiveportals.classic.editor.PortalAnchor.Transform;
import dev.immersiveportals.classic.editor.WandState.Mark;
import dev.immersiveportals.classic.editor.WandState.Mode;

public class WandInteraction {

    private WandInteraction() {}

    public static void undo(EntityPlayerMP player, ItemStack stack, WandState state) {
        if (!state.pending()) {
            EditHistory.undo(player);
        } else if (state.marks()
            .isEmpty()) {
                state.clear(stack);
                PortalEdit.notifyPlayer(player, "cancel");
            } else {
                state.draft(
                    stack,
                    state.marks()
                        .subList(
                            0,
                            state.marks()
                                .size() - 1));
                player.worldObj.playSoundAtEntity(player, "random.click", 0.3F, 0.75F);
            }
    }

    public static void click(EntityPlayerMP player, ItemStack stack, WandState state) {
        click(player, stack, state, Transform.NONE);
    }

    public static void click(EntityPlayerMP player, ItemStack stack, WandState state, Transform transform) {
        click(player, stack, state, transform, 0, false);
    }

    public static void click(EntityPlayerMP player, ItemStack stack, WandState state, Transform transform, long gesture,
        boolean move) {
        var registry = PortalRegistry.get(player.worldObj);
        PortalEdit.requirePermission(registry, player, null);
        if (gesture != 0 && (state.mode() != Mode.DRAG || state.pending())) {
            throw new CommandException("ipclassic.error.changed");
        }
        if (!transform.equals(Transform.NONE) && (state.mode() != Mode.COPY || state.selection() == null))
            throw new CommandException("ipclassic.error.changed");
        if (state.entry() != null || state.move() != null || state.mode() == Mode.QUICK) {
            throw new CommandException("ipclassic.error.changed");
        }
        if (state.mode() == Mode.MANUAL) {
            manual(player, stack, state);
        } else if (state.selection() == null) {
            var nearby = registry.nearby(player.dimension, PortalAnchor.eye(player), PortalAnchor.RANGE);
            PortalFace hit = PortalAnchor.select(player, nearby, false);
            if (hit == null) throw new CommandException("ipclassic.error.aim");
            editable(player, registry, hit.group());
            var handle = WandGeometry.handle(player, hit, move);
            if (state.mode() == Mode.DRAG && handle.grip() == null) throw new CommandException("ipclassic.error.aim");
            state.select(stack, hit, handle, gesture);
            PortalEdit
                .notifyPlayer(player, state.mode() == Mode.COPY ? "copied" : "drag", PortalEdit.shortId(hit.group()));
        } else {
            var selected = state.selection();
            PortalGroup group = registry.find(selected.id());
            if (group == null) throw new CommandException("ipclassic.error.missing");
            editable(player, registry, group);
            var source = registry.faces(group)
                .stream()
                .filter(selected::matches)
                .findFirst()
                .orElseThrow(() -> new CommandException("ipclassic.error.changed"));
            if (state.mode() == Mode.COPY) paste(player, state, source, transform);
            else drag(player, state, source);
            state.clear(stack);
        }
        player.worldObj.playSoundAtEntity(
            player,
            "random.orb",
            0.26F,
            1 + state.marks()
                .size() * 0.13F);
    }

    private static void editable(EntityPlayerMP player, PortalRegistry registry, PortalGroup group) {
        PortalEdit.requirePermission(registry, player, group);
        if (group.primary()
            .hasFlag(PortalFlags.FRAME_BOUND)) throw new CommandException("ipclassic.error.frame");
        if (group.primary()
            .hasFlag(PortalFlags.MIRROR)) throw new CommandException("ipclassic.error.mirror");
    }

    protected static void checkPoint(EntityPlayerMP player, Vec3D point) {
        PortalEdit.checkPosition(player.dimension, point);
        int x = MathHelper.floor_double(point.x());
        int y = Math.min(255, MathHelper.floor_double(point.y()));
        int z = MathHelper.floor_double(point.z());
        WorldServer world = player.getServerForPlayer();
        if (!world.blockExists(x, y, z) || !Protection.allowUse(player, world, x, y, z)) {
            throw new CommandException("ipclassic.error.block");
        }
    }

    private static Vec3D cursor(EntityPlayerMP player, WandState state) {
        var cursor = WandGeometry.cursor(player, state);
        if (!cursor.visible()) throw new CommandException("ipclassic.error.block");
        checkPoint(player, cursor.point());
        return cursor.point();
    }

    private static void manual(EntityPlayerMP player, ItemStack stack, WandState state) {
        var marks = new ArrayList<>(state.marks());
        int step = marks.size() % 3;
        if (step != 0 && marks.get(marks.size() - 1)
            .dimension() != player.dimension) {
            throw new CommandException("ipclassic.error.sameDimension");
        }
        var point = cursor(player, state);
        if (step == 1) {
            double width = marks.get(marks.size() - 1)
                .point()
                .distanceTo(point);
            if (width < PortalEdit.MIN_SIZE || width > PortalGroup.MAX_SIZE) {
                throw new CommandException("ipclassic.error.size");
            }
        }
        marks.add(new Mark(player.dimension, point));
        if (marks.size() == 5) {
            var entry = WandGeometry.opening(marks, 0);
            double width = marks.get(3)
                .point()
                .distanceTo(point);
            PortalEdit.checkSize(entry.width(), entry.height(), width / entry.width());
            if (WandGeometry.exitHeight(marks) < PortalEdit.MIN_SIZE)
                throw new CommandException("ipclassic.error.size");
        }
        if (step == 2 && !WandGeometry.opening(marks, marks.size() - 3)
            .valid()) {
            throw new CommandException("ipclassic.error.corner");
        }
        if (marks.size() < 6) {
            state.draft(stack, marks);
            if (marks.size() == 3) PortalEdit.notifyPlayer(player, "gridEntry");
            return;
        }
        var entry = WandGeometry.opening(marks, 0);
        var exit = WandGeometry.opening(marks, 3);
        if (!entry.valid() || !exit.valid()) throw new CommandException("ipclassic.error.corner");
        int dimension = marks.get(0)
            .dimension();
        double scale = exit.width() / entry.width();
        PortalEdit.checkSize(entry.width(), entry.height(), scale);
        if (PortalAnchor.coincident(
            dimension,
            entry.frame()
                .origin(),
            player.dimension,
            exit.frame()
                .origin())) {
            throw new CommandException("ipclassic.error.overlap");
        }
        var rotation = exit.frame()
            .reversed()
            .orientation()
            .mul(
                entry.frame()
                    .orientation()
                    .inverse());
        var spec = new PortalSpec(
            UUID.randomUUID(),
            GroupRole.PRIMARY,
            entry.frame()
                .origin(),
            entry.frame()
                .orientation(),
            RectShape.centered(entry.width(), entry.height()),
            Integer.toString(player.dimension),
            exit.frame()
                .origin(),
            rotation,
            scale,
            PortalFlags.DEFAULTS,
            player.getUniqueID());
        PortalEdit.register(player, new PortalGroup(dimension, spec, true, true));
        state.clear(stack);
    }

    private static void paste(EntityPlayerMP player, WandState state, PortalFace source, Transform transform) {
        var cursor = WandGeometry.cursor(player, state);
        if (!cursor.visible()) throw new CommandException("ipclassic.error.block");
        checkPoint(player, cursor.point());
        var anchor = WandGeometry.paste(player, state, cursor, transform);
        checkPoint(player, anchor.center());
        if (anchor.overlapsCopy(source)) throw new CommandException("ipclassic.error.overlap");
        var original = PortalSpec.fromSnapshot(
            source.portal(),
            source.group()
                .id(),
            GroupRole.PRIMARY,
            player.getUniqueID());
        var orientation = anchor.frame()
            .orientation();
        var rotation = original.rotation()
            .mul(original.orientation())
            .mul(orientation.inverse());
        var spec = new PortalSpec(
            UUID.randomUUID(),
            GroupRole.PRIMARY,
            anchor.center(),
            orientation,
            original.shape(),
            original.targetDimension(),
            original.exitOrigin(),
            rotation,
            original.scale(),
            original.flags(),
            player.getUniqueID());
        // A second return surface on top of the original exit would make the return path ambiguous.
        PortalEdit.register(
            player,
            new PortalGroup(
                player.dimension,
                spec,
                false,
                source.group()
                    .twoSided()));
        PortalEdit.notifyPlayer(player, "paste");
    }

    private static void drag(EntityPlayerMP player, WandState state, PortalFace source) {
        if (!source.portal()
            .dimension()
            .equals(Integer.toString(player.dimension))
            || source.portal()
                .distanceTo(PortalAnchor.eye(player)) > PortalAnchor.RANGE) {
            throw new CommandException("ipclassic.error.changed");
        }
        var before = WandGeometry.opening(source);
        var after = WandGeometry.drag(player, before, state);
        if (before.equals(after)) return;
        if (!WandGeometry.validResize(source, after)) throw new CommandException("ipclassic.error.corner");
        checkPoint(
            player,
            after.corner(
                state.selection()
                    .u(),
                state.selection()
                    .v()));
        var group = source.group();
        var edit = new PortalEdit(group);
        var spec = group.primary();
        boolean exit = PortalAnchor.atExit(source.role());
        double ratio = exit ? spec.scale() : 1;
        double w = after.width() / ratio;
        double h = after.height() / ratio;
        PortalEdit.checkSize(w, h, spec.scale());
        edit.resize(w, h);
        var bounds = source.portal()
            .shape()
            .bounds();
        var frame = after.frame();
        Vec3D movedOrigin = frame.toWorld(
            -bounds.centerU() * after.width() / before.width(),
            -bounds.centerV() * after.height() / before.height(),
            0);
        edit.move(exit, player.dimension, movedOrigin);
        edit.save(player);
    }
}
