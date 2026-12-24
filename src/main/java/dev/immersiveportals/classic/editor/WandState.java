package dev.immersiveportals.classic.editor;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraftforge.common.util.ForgeDirection;

import dev.immersiveportals.classic.api.PortalFace;
import dev.immersiveportals.classic.api.PortalGroup;
import dev.immersiveportals.classic.core.geom.Shape2D;
import dev.immersiveportals.classic.core.math.Vec3D;
import dev.immersiveportals.classic.core.portal.GroupRole;
import dev.immersiveportals.classic.core.portal.PortalSpecCodec;
import dev.immersiveportals.classic.editor.WandGeometry.Handle;

public record WandState(double width, double height, boolean flat, PortalAnchor entry, Move move, long stamp, Mode mode,
    int grid, List<Mark> marks, Selection selection, Drag drag) {

    private static final String KEY = "PortalEditor";
    private static final WandState DEFAULT = new WandState(2, 3, false, null, null, 0);
    public static final int MAX_DIVISIONS = 64;

    public static String snapKey(int grid) {
        return switch (grid) {
            case 0 -> "snap.free";
            case 2 -> "snap.center";
            case 1 -> "snap.edge";
            default -> "snap.fine";
        };
    }

    public enum Mode {

        QUICK,
        MANUAL,
        DRAG,
        COPY;

        public String key() {
            return "grid." + name().toLowerCase(Locale.ROOT);
        }

        public int grid(int divisions) {
            return !validGrid(divisions) || this == QUICK && divisions > 2 ? DEFAULT.grid() : divisions;
        }
    }

    public enum Lock {

        FREE,
        WIDTH,
        HEIGHT,
        ASPECT;

        public String key() {
            return "drag." + name().toLowerCase(Locale.ROOT);
        }
    }

    public record Drag(Lock lock, boolean centered) {

        public static final Drag DEFAULT = new Drag(Lock.FREE, false);

        public int code() {
            return lock.ordinal() * 2 + (centered ? 1 : 0);
        }

        public static Drag decode(int code) {
            var locks = Lock.values();
            if (code < 0 || code >= locks.length * 2) return null;
            return code == 0 ? DEFAULT : new Drag(locks[code / 2], (code & 1) != 0);
        }
    }

    public record Move(UUID id, boolean exit, int version, double width, double height) {}

    public record Mark(int dimension, Vec3D point) {}

    public record Selection(UUID id, GroupRole role, int version, double width, double height, int u, int v,
        Vec3D grip) {

        public Selection(UUID id, GroupRole role, int version, double width, double height, int u, int v) {
            this(id, role, version, width, height, u, v, null);
        }

        public boolean matches(PortalFace face) {
            return face.role() == role && face.group()
                .id()
                .equals(id) && version == EditorMessage.version(face.group());
        }
    }

    public WandState(double width, double height, boolean flat, PortalAnchor entry, Move move, long stamp) {
        this(width, height, flat, entry, move, stamp, Mode.QUICK, 1, List.of(), null);
    }

    public WandState(double width, double height, boolean flat, PortalAnchor entry, Move move, long stamp, Mode mode,
        int grid, List<Mark> marks, Selection selection) {
        this(width, height, flat, entry, move, stamp, mode, grid, marks, selection, Drag.DEFAULT);
    }

    public static boolean validGrid(int value) {
        return value >= 0 && value <= MAX_DIVISIONS;
    }

    public int activeGrid() {
        return move == null ? grid : Mode.QUICK.grid(grid);
    }

    public static int fineGrid(int divisions) {
        return Math.max(3, Math.min(MAX_DIVISIONS, divisions));
    }

    public static int nextGrid(int current, int step) {
        if (!validGrid(current)) return DEFAULT.grid();
        return current > 2 ? fineGrid(current + step) : Math.floorMod(current + step, 3);
    }

    public boolean pending() {
        return entry != null || move != null || !marks.isEmpty() || selection != null;
    }

    public double previewWidth() {
        if (selection != null) return selection.width();
        return move == null ? width : move.width();
    }

    public double previewHeight() {
        if (selection != null) return selection.height();
        return move == null ? height : move.height();
    }

    public byte[] previewBytes(ItemStack stack) {
        if ((move == null && selection == null) || !stack.hasTagCompound()) return new byte[0];
        var tag = stack.getTagCompound()
            .getCompoundTag(KEY);
        var data = tag.getByteArray("Outline");
        return tag.getLong("Stamp") == stamp && data.length <= PortalSpecCodec.MAX_PREVIEW_BYTES ? data : new byte[0];
    }

    public static WandState read(ItemStack stack) {
        if (!stack.hasTagCompound() || !stack.getTagCompound()
            .hasKey(KEY)) return DEFAULT;
        NBTTagCompound tag = stack.getTagCompound()
            .getCompoundTag(KEY);
        double width = tag.getDouble("Width");
        double height = tag.getDouble("Height");
        if (!(width >= PortalEdit.MIN_SIZE && width <= PortalGroup.MAX_SIZE
            && height >= PortalEdit.MIN_SIZE
            && height <= PortalGroup.MAX_SIZE)) return DEFAULT;
        int modeId = tag.getInteger("Mode");
        int grid = tag.hasKey("Grid") ? tag.getInteger("Grid") : 2;
        if (modeId < 0 || modeId >= Mode.values().length || !validGrid(grid)) return DEFAULT;
        Mode mode = Mode.values()[modeId];
        grid = mode.grid(grid);
        var drag = Drag.decode(tag.getByte("Drag"));
        if (drag == null) drag = Drag.DEFAULT;
        PortalAnchor anchor = null;
        Move move = null;
        Selection selection = null;
        List<Mark> marks = List.of();
        if (tag.hasKey("Facing")) {
            ForgeDirection direction = ForgeDirection.getOrientation(tag.getInteger("Facing"));
            Vec3D point = readPoint(tag);
            if (direction != ForgeDirection.UNKNOWN && point != null) {
                anchor = new PortalAnchor(
                    tag.getInteger("Dimension"),
                    point,
                    direction,
                    tag.getInteger("RotX"),
                    tag.getInteger("RotY"),
                    tag.getInteger("RotZ"));
            }
        } else if (tag.hasKey("IdMost")) {
            double w = tag.getDouble("MoveWidth");
            double h = tag.getDouble("MoveHeight");
            if (!(w > 0 && w <= PortalGroup.MAX_SIZE && h > 0 && h <= PortalGroup.MAX_SIZE)) return DEFAULT;
            UUID id = new UUID(tag.getLong("IdMost"), tag.getLong("IdLeast"));
            if (tag.hasKey("Role") && (mode == Mode.COPY || mode == Mode.DRAG)) {
                int role = tag.getInteger("Role");
                int u = tag.getInteger("U");
                int v = tag.getInteger("V");
                if (role < 0 || role >= GroupRole.values().length || u < -1 || u > 1 || v < -1 || v > 1) return DEFAULT;
                Vec3D grip = null;
                if (mode == Mode.DRAG && tag.hasKey("GripX")) {
                    grip = new Vec3D(tag.getDouble("GripX"), tag.getDouble("GripY"), tag.getDouble("GripZ"));
                    if (!grip.isFinite() || grip.maxAbsComponent() > PortalGroup.MAX_SIZE) return DEFAULT;
                }
                selection = new Selection(id, GroupRole.values()[role], tag.getInteger("Version"), w, h, u, v, grip);
            } else {
                move = new Move(id, tag.getBoolean("Exit"), tag.getInteger("Version"), w, h);
            }
        } else if (mode == Mode.MANUAL && tag.hasKey("Points")) {
            int count = tag.getInteger("Points");
            if (count < 1 || count > 5) return DEFAULT;
            var draft = new ArrayList<Mark>(count);
            for (int i = 0; i < count; i++) {
                var mark = tag.getCompoundTag("Point" + i);
                Vec3D point = readPoint(mark);
                if (point == null) return DEFAULT;
                int dimension = mark.getInteger("Dimension");
                if (i % 3 != 0 && dimension != draft.get(i - 1)
                    .dimension()) return DEFAULT;
                draft.add(new Mark(dimension, point));
            }
            if (count >= 3 && !WandGeometry.opening(draft, 0)
                .valid()) return DEFAULT;
            marks = List.copyOf(draft);
        }
        return new WandState(
            width,
            height,
            tag.getBoolean("Flat"),
            anchor,
            move,
            tag.getLong("Stamp"),
            mode,
            grid,
            marks,
            selection,
            drag);
    }

    private static Vec3D readPoint(NBTTagCompound tag) {
        Vec3D point = new Vec3D(tag.getDouble("X"), tag.getDouble("Y"), tag.getDouble("Z"));
        return point.isFinite() && point.maxAbsComponent() <= 29999000 && point.y() >= 0 && point.y() <= 256 ? point
            : null;
    }

    private static void writePoint(NBTTagCompound tag, int dimension, Vec3D point) {
        tag.setInteger("Dimension", dimension);
        tag.setDouble("X", point.x());
        tag.setDouble("Y", point.y());
        tag.setDouble("Z", point.z());
    }

    public static void preset(ItemStack stack, Mode mode) {
        var tag = new NBTTagCompound();
        tag.setDouble("Width", DEFAULT.width);
        tag.setDouble("Height", DEFAULT.height);
        tag.setInteger("Mode", mode.ordinal());
        tag.setInteger("Grid", DEFAULT.grid);
        stack.setTagInfo(KEY, tag);
    }

    public static void configure(ItemStack stack, double width, double height, boolean flat) {
        DEFAULT.settings(stack, width, height, flat, Mode.QUICK, DEFAULT.grid());
    }

    public void align(ItemStack stack, boolean horizontal) {
        settings(stack, width, height, horizontal, mode, grid);
    }

    public void settings(ItemStack stack, double w, double h, boolean horizontal, Mode selected, int divisions) {
        settings(stack, w, h, horizontal, selected, divisions, drag);
    }

    public void settings(ItemStack stack, double w, double h, boolean horizontal, Mode selected, int divisions,
        Drag constraints) {
        PortalEdit.checkSize(w, h, 1);
        var updated = configured(w, h, horizontal, selected, divisions, constraints);
        updated.write(stack, updated.stamp == stamp ? previewBytes(stack) : null);
    }

    protected WandState configured(double w, double h, boolean horizontal, Mode selected, int divisions,
        Drag constraints) {
        boolean switchingMode = pending() && selected != mode;
        return new WandState(
            pending() && !switchingMode ? width : w,
            pending() && !switchingMode ? height : h,
            horizontal,
            switchingMode ? null : entry,
            switchingMode ? null : move,
            switchingMode ? nextStamp() : stamp,
            selected,
            selected.grid(divisions),
            switchingMode ? List.of() : marks,
            switchingMode ? null : selection,
            constraints);
    }

    private static long nextStamp() {
        return UUID.randomUUID()
            .getLeastSignificantBits();
    }

    public void start(ItemStack stack, PortalAnchor anchor) {
        new WandState(width, height, flat, anchor, null, nextStamp(), mode, grid, List.of(), null, drag).write(stack);
    }

    public void startMove(ItemStack stack, PortalGroup group, boolean exit) {
        var spec = group.primary();
        var bounds = spec.shape()
            .bounds();
        double scale = exit ? spec.scale() : 1;
        var moving = new Move(
            group.id(),
            exit,
            EditorMessage.version(group),
            bounds.width() * scale,
            bounds.height() * scale);
        Shape2D displayed = exit ? spec.shape()
            .forExit(scale) : spec.shape();
        new WandState(width, height, flat, null, moving, nextStamp(), mode, grid, List.of(), null, drag)
            .write(stack, PortalSpecCodec.encodePreview(displayed));
    }

    public void draft(ItemStack stack, List<Mark> points) {
        new WandState(width, height, flat, null, null, nextStamp(), mode, grid, points, null, drag).write(stack);
    }

    public void select(ItemStack stack, PortalFace face, int u, int v) {
        select(stack, face, new Handle(u, v), 0);
    }

    public void select(ItemStack stack, PortalFace face, Handle handle, long gesture) {
        var bounds = face.portal()
            .shape()
            .bounds();
        var target = new Selection(
            face.group()
                .id(),
            face.role(),
            EditorMessage.version(face.group()),
            bounds.width(),
            bounds.height(),
            handle.u(),
            handle.v(),
            mode == Mode.DRAG ? handle.grip() : null);
        long session = gesture != 0 ? gesture : nextStamp();
        new WandState(width, height, flat, null, null, session, mode, grid, List.of(), target, drag).write(
            stack,
            mode == Mode.COPY ? PortalSpecCodec.encodePreview(
                face.portal()
                    .shape())
                : null);
    }

    public void clear(ItemStack stack) {
        draft(stack, List.of());
    }

    private void write(ItemStack stack) {
        write(stack, null);
    }

    private void write(ItemStack stack, byte[] outline) {
        var tag = new NBTTagCompound();
        if (outline != null && outline.length > 0) tag.setByteArray("Outline", outline);
        tag.setDouble("Width", width);
        tag.setDouble("Height", height);
        tag.setBoolean("Flat", flat);
        tag.setInteger("Mode", mode.ordinal());
        tag.setInteger("Grid", grid);
        if (!drag.equals(Drag.DEFAULT)) tag.setByte("Drag", (byte) drag.code());
        tag.setLong("Stamp", stamp);
        if (entry != null) {
            writePoint(tag, entry.dimension(), entry.center());
            tag.setInteger(
                "Facing",
                entry.facing()
                    .ordinal());
            if (entry.rotX() != 0) tag.setInteger("RotX", entry.rotX());
            if (entry.rotY() != 0) tag.setInteger("RotY", entry.rotY());
            if (entry.rotZ() != 0) tag.setInteger("RotZ", entry.rotZ());
        }
        if (move != null || selection != null) {
            UUID id = move == null ? selection.id() : move.id();
            tag.setLong("IdMost", id.getMostSignificantBits());
            tag.setLong("IdLeast", id.getLeastSignificantBits());
            tag.setDouble("MoveWidth", previewWidth());
            tag.setDouble("MoveHeight", previewHeight());
            tag.setInteger("Version", move == null ? selection.version() : move.version());
            if (move != null) tag.setBoolean("Exit", move.exit());
            if (selection != null) {
                tag.setInteger(
                    "Role",
                    selection.role()
                        .ordinal());
                tag.setInteger("U", selection.u());
                tag.setInteger("V", selection.v());
                if (selection.grip() != null) {
                    tag.setDouble(
                        "GripX",
                        selection.grip()
                            .x());
                    tag.setDouble(
                        "GripY",
                        selection.grip()
                            .y());
                    tag.setDouble(
                        "GripZ",
                        selection.grip()
                            .z());
                }
            }
        }
        if (!marks.isEmpty()) {
            tag.setInteger("Points", marks.size());
            for (int i = 0; i < marks.size(); i++) {
                var child = new NBTTagCompound();
                writePoint(
                    child,
                    marks.get(i)
                        .dimension(),
                    marks.get(i)
                        .point());
                tag.setTag("Point" + i, child);
            }
        }
        stack.setTagInfo(KEY, tag);
    }
}
