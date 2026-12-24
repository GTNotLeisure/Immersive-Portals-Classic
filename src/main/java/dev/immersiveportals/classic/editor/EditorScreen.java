package dev.immersiveportals.classic.editor;

import static dev.immersiveportals.classic.editor.EditorStyle.AQUA;
import static dev.immersiveportals.classic.editor.EditorStyle.GOLD;
import static dev.immersiveportals.classic.editor.EditorStyle.ICE;
import static dev.immersiveportals.classic.editor.EditorStyle.MINT;
import static dev.immersiveportals.classic.editor.EditorStyle.MUTED;
import static dev.immersiveportals.classic.editor.EditorStyle.RED;
import static dev.immersiveportals.classic.editor.EditorStyle.TEXT_DARK;
import static dev.immersiveportals.classic.editor.EditorStyle.TEXT_MUTED;
import static dev.immersiveportals.classic.editor.EditorStyle.text;

import java.util.ArrayList;
import java.util.List;
import java.util.function.DoubleConsumer;
import java.util.function.IntConsumer;

import net.minecraft.client.gui.GuiButton;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.gui.GuiTextField;

import org.lwjgl.input.Keyboard;
import org.lwjgl.input.Mouse;
import org.lwjgl.opengl.GL11;

import cpw.mods.fml.relauncher.Side;
import cpw.mods.fml.relauncher.SideOnly;
import dev.immersiveportals.classic.api.PortalFace;
import dev.immersiveportals.classic.api.PortalGroup;
import dev.immersiveportals.classic.client.ClientPortals;
import dev.immersiveportals.classic.client.PortalHandoff;
import dev.immersiveportals.classic.client.render.PortalDistantTerrain;
import dev.immersiveportals.classic.client.render.PortalFragments;
import dev.immersiveportals.classic.client.render.PortalRenderer;
import dev.immersiveportals.classic.config.PortalConfig;
import dev.immersiveportals.classic.core.portal.PortalEdge;
import dev.immersiveportals.classic.core.portal.PortalFlags;
import dev.immersiveportals.classic.editor.EditorMessage.Action;
import dev.immersiveportals.classic.editor.EditorStyle.Control;
import dev.immersiveportals.classic.editor.PortalPattern.Form;
import dev.immersiveportals.classic.editor.WandGeometry.Opening;
import dev.immersiveportals.classic.editor.WandState.Drag;
import dev.immersiveportals.classic.editor.WandState.Lock;
import dev.immersiveportals.classic.frameless.DoorTool;
import dev.immersiveportals.classic.net.PortalNetwork;

@SideOnly(Side.CLIENT)
public class EditorScreen extends GuiScreen {

    private static final int SIDEBAR = 68;
    private static final int CONTENT = 248;
    private static final int WIDTH = SIDEBAR + CONTENT;
    private static final int HEIGHT = 214;
    private static final int DANGER_DARK = 0xffaa0000;
    private static final int GOOD_DARK = 0xff007a00;
    private static final int GOLD_DARK = 0xff9a5a00;

    private enum Page {
        PORTAL,
        SHAPE,
        WAND,
        STATS
    }

    private enum Statistics {
        SESSION,
        TOOLS,
        TERRAIN,
        TIMINGS
    }

    private record NumField(GuiTextField field, String initial, DoubleConsumer onDouble, IntConsumer onInt,
        IntConsumer step, String tip) {

        private boolean hit(int x, int y, int margin) {
            return x >= field.xPosition - margin && x < field.xPosition + field.width + margin
                && y >= field.yPosition - margin
                && y < field.yPosition + field.height + margin;
        }
    }

    private Statistics statistics = Statistics.SESSION;
    private final WandState state;
    private final PortalGroup group;
    private final boolean frameBound;
    private final EditorSelection selection = new EditorSelection();
    private final boolean aimedExit;
    private Page page;
    private ShapeCanvas canvas;
    private final PlacementPreview clearance = new PlacementPreview();
    private Opening worldDraft;
    private PlacementSpace draftSpace;
    private int left;
    private int top;
    private boolean confirming;
    private double wandWidth;
    private double wandHeight;
    private boolean flat;
    private double portalWidth;
    private double portalHeight;
    private double scale;
    private int rotX;
    private int yaw;
    private int rotZ;
    private WandState.Mode mode;
    private int grid;
    private Drag drag;
    private int flags;
    private boolean twoWay;
    private boolean twoSided;
    private final List<NumField> numFields = new ArrayList<>();
    private final List<Object> traversal = new ArrayList<>();
    private final ToolScroll scroll = new ToolScroll();
    private int focus = -1;
    private int slot = -1;
    private NumField invalid;

    public EditorScreen(WandState state, PortalFace face, boolean settings) {
        this.state = state;
        mode = state.mode();
        grid = state.activeGrid();
        drag = state.drag();
        group = face == null ? null : face.group();
        aimedExit = face != null && PortalAnchor.atExit(face.role());
        page = settings || group == null ? Page.WAND : Page.PORTAL;
        frameBound = group != null && group.primary()
            .hasFlag(PortalFlags.FRAME_BOUND);
        wandWidth = state.width();
        wandHeight = state.height();
        flat = state.flat();
        if (group != null) {
            var spec = group.primary();
            portalWidth = spec.shape()
                .bounds()
                .width();
            portalHeight = spec.shape()
                .bounds()
                .height();
            scale = spec.scale();
            flags = spec.flags();
            twoWay = group.twoWay();
            twoSided = group.twoSided();
        }
    }

    @Override
    public boolean doesGuiPauseGame() {
        return false;
    }

    @Override
    public void initGui() {
        Keyboard.enableRepeatEvents(true);
        if (slot < 0 && mc.thePlayer != null) slot = mc.thePlayer.inventory.currentItem;
        left = (width - WIDTH) / 2;
        top = (height - HEIGHT) / 2;
        focus = -1;
        scroll.clear();
        selection.tick(group, slot);
        controls();
    }

    public void access(long token, boolean selected) {
        if (!selection.receive(token, selected)) return;
        if (!selection.editable(group)) {
            confirming = false;
            worldDraft = null;
            if (page == Page.SHAPE) page = Page.PORTAL;
        }
        focus = -1;
        scroll.clear();
        controls();
    }

    @Override
    public void updateScreen() {
        if (mc.thePlayer == null || mc.thePlayer.inventory.currentItem != slot
            || !DoorTool.isTuner(mc.thePlayer.getHeldItem())) {
            mc.displayGuiScreen(null);
            return;
        }
        selection.tick(group, slot);
        if (worldDraft != null) {
            if (!canPreview()) worldDraft = null;
            else if (mc.thePlayer.ticksExisted % 10 == 0) draftSpace = clearance.check(mc, worldDraft, group.id());
        }
        for (var nf : numFields) nf.field.updateCursorCounter();
    }

    @Override
    public void onGuiClosed() {
        releaseField();
        Keyboard.enableRepeatEvents(false);
    }

    private void releaseField() {
        var current = editing();
        if (current != null) current.field.setFocused(false);
    }

    private void controls() {
        releaseField();
        buttonList.clear();
        numFields.clear();
        traversal.clear();
        invalid = null;
        if (confirming) {
            button(SIDEBAR + 10, 184, 110, "cancel", AQUA, text("tip.cancel"), () -> confirming = false);
            button(SIDEBAR + 128, 184, 110, "confirm", RED, text("tip.remove"), () -> send(Action.DELETE));
            return;
        }
        sideTab(34, "portal", Page.PORTAL, group != null, text("tip.tabPortal"));
        sideTab(56, "shape", Page.SHAPE, selection.editable(group) && !frameBound, text("tip.tabShape"));
        sideTab(78, "wand", Page.WAND, true, text("tip.tabTool"));
        sideTab(100, "stats", Page.STATS, true, text("tip.tabStats"));
        button(8, 186, SIDEBAR - 16, "close", MUTED, text("tip.close"), () -> mc.displayGuiScreen(null));

        if (page == Page.SHAPE) {
            if (canvas == null && group != null) {
                canvas = new ShapeCanvas(
                    group.primary()
                        .shape(),
                    portalWidth,
                    portalHeight);
            }
            if (canvas != null) traversal.add(canvas);
            shapeControls();
            return;
        }
        if (page == Page.PORTAL) portalControls();
        if (page == Page.WAND && !EditorAccess.allowed()) return;
        if (page == Page.WAND) wandControls();
        if (page == Page.STATS) {
            statisticTab(SIDEBAR + 10, "totals", Statistics.SESSION);
            statisticTab(SIDEBAR + 68, "tools", Statistics.TOOLS);
            statisticTab(SIDEBAR + 126, "terrain", Statistics.TERRAIN);
            statisticTab(SIDEBAR + 184, "timings", Statistics.TIMINGS);
        } else if (page == Page.WAND) {
            button(SIDEBAR + 10, 186, 110, "undo", GOLD, text("tip.undo"), () -> send(Action.UNDO));
            button(SIDEBAR + 128, 186, 110, "reset", AQUA, text("tip.resetRot"), () -> {
                EditorHud.resetPlacementYaw();
                if (!state.pending()) {
                    wandWidth = 2;
                    wandHeight = 3;
                }
                flat = false;
                grid = 1;
                autoSaveWand();
            });
        } else if (page == Page.PORTAL && selection.editable(group) && !frameBound) {
            flag(SIDEBAR + 10, 186, 72, "gravity", PortalFlags.ROTATES_GRAVITY, text("tip.gravity"));
            flag(SIDEBAR + 86, 186, 72, "flow", PortalFlags.EDGE_FLOW, text("tip.flow"));
            button(
                SIDEBAR + 162,
                186,
                76,
                "save",
                MINT,
                text("tip.save"),
                () -> send(Action.UPDATE)).enabled = validSize();
        }
    }

    private void portalControls() {
        if (!selection.editable(group)) return;
        int x0 = SIDEBAR + 10;
        if (!frameBound) {
            var edge = PortalEdge.of(flags);
            var border = button(
                x0 + 132,
                32,
                96,
                "edge",
                edge == PortalEdge.EMBER ? GOLD : edge == PortalEdge.OFF ? MUTED : MINT,
                text("tip.edge"),
                () -> flags = edge.next()
                    .apply(flags));
            border.displayString = text("ui.edge", text(edge.key()));

            numBox(
                x0 + 34,
                54,
                42,
                PortalReport.number(portalWidth),
                text("tip.width"),
                value -> setPortalSize(true, value),
                null,
                step -> setPortalSize(true, resized(portalWidth, step)));
            numBox(
                x0 + 150,
                54,
                42,
                PortalReport.number(portalHeight),
                text("tip.height"),
                value -> setPortalSize(false, value),
                null,
                step -> setPortalSize(false, resized(portalHeight, step)));
            numBox(
                x0 + 34,
                75,
                42,
                PortalReport.number(scale),
                text("tip.scale"),
                value -> scale = clamp(value, 1 / PortalGroup.MAX_SCALE, PortalGroup.MAX_SCALE),
                null,
                step -> scale = clamp(Math.scalb(scale, step), 1 / PortalGroup.MAX_SCALE, PortalGroup.MAX_SCALE));

            numBox(
                x0 + 114,
                75,
                32,
                Integer.toString(rotX),
                text("tip.rotX"),
                null,
                value -> rotX = value % 360,
                step -> rotX = (rotX + step * stepDeg()) % 360);
            numBox(
                x0 + 154,
                75,
                32,
                Integer.toString(yaw),
                text("tip.rotY"),
                null,
                value -> yaw = value % 360,
                step -> yaw = (yaw + step * stepDeg()) % 360);
            numBox(
                x0 + 194,
                75,
                32,
                Integer.toString(rotZ),
                text("tip.rotZ"),
                null,
                value -> rotZ = value % 360,
                step -> rotZ = (rotZ + step * stepDeg()) % 360);

            boolean mirror = PortalFlags.has(flags, PortalFlags.MIRROR);
            toggle(
                x0,
                99,
                55,
                "twoway",
                twoWay,
                text(mirror ? "error.mirrorTravel" : "tip.twoWay"),
                () -> twoWay = !twoWay).enabled = !mirror;
            toggle(x0 + 57, 99, 55, "twosided", twoSided, text("tip.twoSided"), () -> twoSided = !twoSided);
            var flip = flag(
                x0 + 114,
                99,
                55,
                "flipback",
                PortalFlags.FLIP_BACKFACE,
                text(mirror ? "error.mirrorOption" : "tip.flipback"));
            flip.enabled = twoSided && !mirror;
            flag(x0 + 171, 99, 57, "private", PortalFlags.PLAYER_SPECIFIC, text("tip.private")).enabled = group
                .primary()
                .owner() != null;

            flag(x0, 120, 73, "visible", PortalFlags.VISIBLE, text("tip.visible"));
            flag(
                x0 + 77,
                120,
                73,
                "travel",
                PortalFlags.TELEPORTABLE,
                text(mirror ? "error.mirrorTravel" : "tip.travel")).enabled = !mirror;
            flag(
                x0 + 154,
                120,
                74,
                "interact",
                PortalFlags.INTERACTABLE,
                text(mirror ? "error.mirrorOption" : "tip.interact")).enabled = !mirror;

            button(x0, 145, 58, "moveEntry", aimedExit ? AQUA : GOLD, text("tip.move"), () -> move(false));
            button(x0 + 61, 145, 58, "moveExit", aimedExit ? GOLD : AQUA, text("tip.move"), () -> move(true));
        }
        button(x0 + 122, 145, 52, "details", AQUA, text("tip.details"), () -> send(Action.INFO));
        button(x0 + 177, 145, 51, "delete", RED, text("tip.remove"), () -> confirming = true);
    }

    private void setPortalSize(boolean width, double value) {
        double size = clamp(value, PortalEdit.MIN_SIZE, PortalGroup.MAX_SIZE);
        if (width) portalWidth = size;
        else portalHeight = size;
        canvas = null;
    }

    private void shapeControls() {
        int x0 = SIDEBAR + 8;
        for (var form : Form.values()) {
            boolean chosen = canvas.selected() == form;
            var button = button(
                x0 + 162 + 39 * (form.ordinal() % 2),
                36 + 20 * (form.ordinal() / 2),
                37,
                "shape",
                chosen ? MINT : AQUA,
                text(form == Form.CUSTOM ? "shape.penHint" : form.key()),
                () -> canvas.select(form));
            button.displayString = text(form.key());
            button.active = chosen;
        }
        var current = canvas.selected();
        if (current == Form.ARC || current == Form.CYLINDER) {
            button(x0 + 180, 142, 40, "flip", GOLD, text("shape.rotate"), canvas::flip);
        } else if (current == Form.CUSTOM) {
            button(x0 + 162, 137, 37, "newPath", AQUA, text("shape.newPathHint"), canvas::newContour).enabled = canvas
                .canNewContour();
            button(x0 + 201, 137, 37, "undoPoint", GOLD, text("shape.pointsHint"), canvas::undo).enabled = canvas
                .canUndo();
            button(
                x0 + 162,
                157,
                76,
                canvas.evenOdd() ? "evenOdd" : "nonZero",
                MINT,
                text("shape.fillHint"),
                canvas::toggleFill).active = canvas.evenOdd();
        }
        if (current == Form.RING || current == Form.ARC || current == Form.FRAMELESS) {
            button(x0 + 162, 142, 16, "minus", AQUA, null, () -> canvas.adjust(-1, isShiftKeyDown()));
            button(x0 + 222, 142, 16, "plus", AQUA, null, () -> canvas.adjust(1, isShiftKeyDown()));
        }
        button(x0, 186, 68, "cancel", MUTED, text("tip.cancel"), () -> page = Page.PORTAL);
        button(x0 + 72, 186, 72, "reset", GOLD, text("tip.resetRot"), () -> canvas.select(null));
        button(x0 + 148, 186, 90, "save", MINT, text("tip.save"), () -> send(Action.UPDATE)).enabled = validSize()
            && canvas.draft() != null;
        if (PortalConfig.editorPreview) button(
            8,
            136,
            SIDEBAR - 16,
            "worldDraft",
            AQUA,
            text("tip.worldDraft"),
            this::previewShape).enabled = canPreview();
    }

    private boolean canPreview() {
        return page == Page.SHAPE && canvas != null
            && canvas.draft() != null
            && validSize()
            && PortalConfig.editorPreview
            && !mc.gameSettings.hideGUI
            && selection.editable(group)
            && mc.thePlayer != null
            && mc.thePlayer.dimension == (aimedExit ? Integer.parseInt(
                group.primary()
                    .targetDimension())
                : group.dimension());
    }

    private void previewShape() {
        if (!canPreview()) return;
        canvas.release();
        var edit = new PortalEdit(group);
        edit.geometry(portalWidth, portalHeight, canvas.draft(), scale, rotX, yaw, rotZ);
        var face = edit.specification()
            .toSnapshot(group.id(), Integer.toString(group.dimension()));
        if (aimedExit) face = face.reverse(group.id());
        worldDraft = Opening.at(face.frame(), face.shape());
        draftSpace = clearance.check(mc, worldDraft, group.id());
    }

    public Opening worldDraft() {
        return worldDraft;
    }

    public int draftColor() {
        if (draftSpace == null || draftSpace.unknown()) return GOLD;
        return draftSpace.clear() ? AQUA : RED;
    }

    private void autoSaveWand() {
        EditorHud.configure(state, wandWidth, wandHeight, flat, mode, grid, drag);
    }

    private void wandControls() {
        int x0 = SIDEBAR + 10;
        for (var option : WandState.Mode.values()) {
            var control = button(
                x0 + option.ordinal() * 58,
                34,
                55,
                "wand",
                option == mode ? MINT : AQUA,
                text(state.pending() ? "tuner.modeLocked" : "tip.mode"),
                () -> {
                    mode = option;
                    grid = mode.grid(grid);
                    autoSaveWand();
                });
            control.displayString = text(option.key());
            control.enabled = !state.pending();
            control.active = option == mode;
        }
        if (mode == WandState.Mode.QUICK && !state.pending()) {
            numBox(
                x0 + 34,
                58,
                44,
                PortalReport.number(wandWidth),
                text("tip.width"),
                value -> setWandSize(true, value),
                null,
                step -> setWandSize(true, resized(wandWidth, step)));
            numBox(
                x0 + 148,
                58,
                44,
                PortalReport.number(wandHeight),
                text("tip.height"),
                value -> setWandSize(false, value),
                null,
                step -> setWandSize(false, resized(wandHeight, step)));
        }
        if (state.pending()) button(x0, 58, 228, "clear", GOLD, text("tip.cancel"), () -> send(Action.CANCEL));

        boolean precision = fineSnapAvailable();
        int snapWidth = precision ? 46 : 65;
        for (int i = 0; i < 3; i++) {
            int g = i;
            var sb = button(
                x0 + 34 + i * snapWidth,
                81,
                snapWidth - 3,
                "wand",
                grid == g ? MINT : MUTED,
                text("tip.snap"),
                () -> {
                    grid = g;
                    autoSaveWand();
                });
            sb.displayString = text(WandState.snapKey(g));
            sb.active = grid == g;
        }
        if (precision) {
            numBox(
                x0 + 194,
                81,
                34,
                grid > 2 ? Integer.toString(grid) : "",
                text("tip.fineGrid", WandState.MAX_DIVISIONS),
                null,
                this::setFineGrid,
                step -> setFineGrid(grid > 2 ? grid + step : 16));
        }

        if (mode == WandState.Mode.DRAG && state.move() == null) {
            for (var option : Lock.values()) {
                boolean chosen = drag.lock() == option;
                var control = button(x0 + 58 * option.ordinal(), 105, 55, "wand", chosen ? GOLD : AQUA, null, () -> {
                    drag = new Drag(option, drag.centered());
                    autoSaveWand();
                });
                control.displayString = text(option.key());
                control.active = chosen;
            }
            button(x0, 127, 112, "opposite", !drag.centered() ? MINT : AQUA, null, () -> {
                drag = new Drag(drag.lock(), false);
                autoSaveWand();
            }).active = !drag.centered();
            button(x0 + 116, 127, 112, "centered", drag.centered() ? MINT : AQUA, null, () -> {
                drag = new Drag(drag.lock(), true);
                autoSaveWand();
            }).active = drag.centered();
        }
        if (mode == WandState.Mode.QUICK || mode == WandState.Mode.COPY || state.move() != null) {
            button(x0 + 34, 105, 94, "upright", flat ? MUTED : MINT, text("tip.orient"), () -> {
                flat = false;
                autoSaveWand();
            }).active = !flat;
            button(x0 + 132, 105, 96, "flat", flat ? MINT : MUTED, text("tip.orient"), () -> {
                flat = true;
                autoSaveWand();
            }).active = flat;

            numBox(
                x0 + 34,
                128,
                44,
                Integer.toString(EditorHud.placementRotX()),
                text("tip.rotX"),
                null,
                value -> EditorHud.setPlacementRot(value, EditorHud.placementYaw(), EditorHud.placementRotZ()),
                step -> EditorHud.stepPlacementAxis(0, step * stepDeg()));
            numBox(
                x0 + 106,
                128,
                44,
                Integer.toString(EditorHud.placementYaw()),
                text("tip.rotY"),
                null,
                value -> EditorHud.setPlacementRot(EditorHud.placementRotX(), value, EditorHud.placementRotZ()),
                step -> EditorHud.stepPlacementAxis(1, step * stepDeg()));
            numBox(
                x0 + 178,
                128,
                44,
                Integer.toString(EditorHud.placementRotZ()),
                text("tip.rotZ"),
                null,
                value -> EditorHud.setPlacementRot(EditorHud.placementRotX(), EditorHud.placementYaw(), value),
                step -> EditorHud.stepPlacementAxis(2, step * stepDeg()));
        }
    }

    private boolean fineSnapAvailable() {
        return mode != WandState.Mode.QUICK && state.move() == null && EditorAccess.supported();
    }

    private void setFineGrid(int divisions) {
        int next = WandState.fineGrid(divisions);
        if (grid == next) return;
        grid = next;
        autoSaveWand();
    }

    private void setWandSize(boolean width, double value) {
        double size = clamp(value, PortalEdit.MIN_SIZE, PortalGroup.MAX_SIZE);
        if (width) wandWidth = size;
        else wandHeight = size;
        autoSaveWand();
    }

    private static int stepDeg() {
        return isShiftKeyDown() ? 15 : 45;
    }

    private static double clamp(double v, double lo, double hi) {
        return Math.max(lo, Math.min(hi, v));
    }

    private void numBox(int x, int y, int w, String initial, String tip, DoubleConsumer onDouble, IntConsumer onInt,
        IntConsumer step) {
        var tf = new GuiTextField(fontRendererObj, left + x, top + y + 1, w, 15);
        tf.setMaxStringLength(24);
        tf.setText(initial);
        var field = new NumField(tf, initial, onDouble, onInt, step, tip);
        numFields.add(field);
        traversal.add(field);
    }

    private void move(boolean exit) {
        if (!selection.editable(group) || frameBound) return;
        submit(new EditorMessage(Action.MOVE, WandState.read(mc.thePlayer.getHeldItem()), group).exit(exit));
    }

    private void send(Action action) {
        if (!EditorAccess.allowed() || !selection.editable(group)
            && (action == Action.UPDATE || action == Action.DELETE || action == Action.INFO)) return;
        var current = mc != null && mc.thePlayer != null && mc.thePlayer.getHeldItem() != null
            ? WandState.read(mc.thePlayer.getHeldItem())
            : state;
        var message = new EditorMessage(action, current, group);
        if (action == Action.UPDATE) {
            if (page == Page.SHAPE && canvas != null) message.pattern(canvas.draft());
            message.settings(portalWidth, portalHeight, false)
                .properties(scale, rotX, yaw, rotZ, flags, twoWay, twoSided);
        }
        submit(message);
    }

    private void submit(EditorMessage message) {
        PortalNetwork.sendToServer(message);
        mc.displayGuiScreen(null);
    }

    private boolean validSize() {
        double largest = PortalGroup.MAX_SIZE / Math.max(1, scale);
        if (page == Page.SHAPE && canvas != null && canvas.preview() != null) {
            var bounds = canvas.preview()
                .bounds();
            if (bounds.width() < PortalEdit.MIN_SIZE || bounds.height() < PortalEdit.MIN_SIZE
                || bounds.width() > largest
                || bounds.height() > largest
                || Math.abs(bounds.centerU()) > PortalGroup.MAX_SIZE
                || Math.abs(bounds.centerV()) > PortalGroup.MAX_SIZE) return false;
        }
        return portalWidth >= PortalEdit.MIN_SIZE && portalWidth <= largest
            && portalHeight >= PortalEdit.MIN_SIZE
            && portalHeight <= largest;
    }

    private static double resized(double value, int step) {
        return Math
            .max(PortalEdit.MIN_SIZE, Math.min(PortalGroup.MAX_SIZE, value + step * (isShiftKeyDown() ? 0.25 : 0.5)));
    }

    private void sideTab(int y, String key, Page target, boolean enabled, String tip) {
        var tab = button(8, y, SIDEBAR - 16, key, page == target ? MINT : MUTED, tip, () -> page = target);
        tab.enabled = enabled;
        tab.active = page == target;
    }

    private Control flag(int x, int y, int w, String key, int mask, String tip) {
        return toggle(x, y, w, key, PortalFlags.has(flags, mask), tip, () -> flags ^= mask);
    }

    private Control toggle(int x, int y, int w, String key, boolean value, String tip, Runnable onClick) {
        var toggle = button(x, y, w, key, value ? MINT : MUTED, tip, onClick);
        toggle.active = value;
        toggle.displayString = text("ui.toggle", toggle.displayString, text(value ? "ui.on" : "ui.off"));
        return toggle;
    }

    private Control button(int x, int y, int w, String key, int color, String tip, Runnable action) {
        var button = new Control(buttonList.size(), left + x, top + y, w, text("ui." + key), color, tip, action);
        buttonList.add(button);
        traversal.add(button);
        return button;
    }

    private Object focused() {
        return focus < 0 || focus >= traversal.size() ? null : traversal.get(focus);
    }

    private NumField editing() {
        for (var field : numFields) if (field.field.isFocused()) return field;
        return null;
    }

    private void focus(int index) {
        focus = index;
        if (focused() instanceof NumField nf) {
            nf.field.setFocused(true);
            nf.field.setCursorPositionEnd();
            nf.field.setSelectionPos(0);
        }
    }

    private void advance(int direction) {
        int start = focus;
        var current = editing();
        if (current != null) {
            if (!commitField(current)) return;
            start = traversal.indexOf(current);
            controls();
        }
        if (start < 0) start = direction > 0 ? -1 : 0;
        for (int i = 0; i < traversal.size(); i++) {
            start = Math.floorMod(start + direction, traversal.size());
            if (traversal.get(start) instanceof Control c && (!c.enabled || !c.visible)) continue;
            focus(start);
            return;
        }
    }

    @Override
    protected void keyTyped(char typedChar, int keyCode) {
        scroll.clear();
        if (worldDraft != null) {
            if (!Keyboard.isRepeatEvent() && (keyCode == Keyboard.KEY_ESCAPE || keyCode == Keyboard.KEY_P))
                worldDraft = null;
            return;
        }
        if (page == Page.SHAPE && keyCode == Keyboard.KEY_P) {
            if (!Keyboard.isRepeatEvent()) previewShape();
            return;
        }
        if (keyCode == Keyboard.KEY_TAB) {
            advance(isShiftKeyDown() ? -1 : 1);
            return;
        }
        boolean enter = keyCode == Keyboard.KEY_RETURN || keyCode == Keyboard.KEY_NUMPADENTER;
        var nf = editing();
        if (nf != null) {
            if (keyCode == Keyboard.KEY_ESCAPE || enter) {
                if (enter && !commitField(nf)) return;
                focus = -1;
                controls();
            } else if (keyCode == Keyboard.KEY_UP || keyCode == Keyboard.KEY_DOWN) {
                if (!commitField(nf)) return;
                int index = traversal.indexOf(nf);
                nf.step.accept(keyCode == Keyboard.KEY_UP ? 1 : -1);
                controls();
                focus(index);
            } else if (nf.field.textboxKeyTyped(typedChar, keyCode)) {
                invalid = null;
                nf.field.setTextColor(0xffe0e0e0);
            }
            return;
        }
        if (keyCode == Keyboard.KEY_ESCAPE && confirming) {
            confirming = false;
            focus = -1;
            controls();
            return;
        }
        if (keyCode == Keyboard.KEY_Z && isCtrlKeyDown() && !confirming) {
            if (Keyboard.isRepeatEvent()) return;
            if (page == Page.SHAPE) {
                if (canvas != null) canvas.undo();
                controls();
            } else {
                send(Action.UNDO);
            }
            return;
        }
        if (keyCode == Keyboard.KEY_ESCAPE && page == Page.SHAPE) {
            page = Page.PORTAL;
            focus = -1;
            controls();
            return;
        }
        boolean pen = page == Page.SHAPE && canvas != null && canvas.selected() == Form.CUSTOM;
        if (pen && !isCtrlKeyDown() && (keyCode == Keyboard.KEY_N || keyCode == Keyboard.KEY_F)) {
            if (!Keyboard.isRepeatEvent()) {
                if (keyCode == Keyboard.KEY_F) canvas.toggleFill();
                else canvas.newContour();
                controls();
            }
            return;
        }
        if (page == Page.SHAPE && canvas != null
            && (focused() == canvas || pen && focus < 0)
            && canvas.keyPressed(keyCode, isShiftKeyDown(), isCtrlKeyDown())) {
            controls();
            focus(traversal.indexOf(canvas));
            return;
        }
        if ((enter || keyCode == Keyboard.KEY_SPACE) && !Keyboard.isRepeatEvent()
            && focused() instanceof Control control
            && control.enabled
            && control.visible) {
            int index = focus;
            Page previous = page;
            boolean wasConfirming = confirming;
            super.mouseClicked(control.xPosition + control.width / 2, control.yPosition + control.height / 2, 0);
            super.mouseMovedOrUp(control.xPosition, control.yPosition, 0);
            if (mc.currentScreen == this) {
                controls();
                if (wasConfirming != confirming || previous != page
                    || index >= traversal.size()
                    || !(traversal.get(index) instanceof Control next)
                    || next.id != control.id
                    || !next.enabled) {
                    focus = -1;
                }
            }
            return;
        }
        super.keyTyped(typedChar, keyCode);
    }

    private boolean commitField(NumField nf) {
        String txt = nf.field.getText()
            .trim();
        if (nf.initial.equals(txt)) return true;
        double value;
        try {
            value = Double.parseDouble(txt);
        } catch (NumberFormatException ignored) {
            value = Double.NaN;
        }
        if (!Double.isFinite(value) || nf.onInt != null && (value < Integer.MIN_VALUE || value > Integer.MAX_VALUE)) {
            invalid = nf;
            nf.field.setTextColor(RED);
            return false;
        }
        if (nf.onDouble != null) nf.onDouble.accept(value);
        else if (nf.onInt != null) nf.onInt.accept((int) Math.round(value));
        return true;
    }

    @Override
    protected void mouseClicked(int mouseX, int mouseY, int button) {
        scroll.clear();
        if (worldDraft != null) {
            worldDraft = null;
            return;
        }
        var current = editing();
        if (current != null && !current.hit(mouseX, mouseY, 0)) {
            if (!commitField(current)) return;
            controls();
        }
        focus = -1;
        for (var nf : numFields) {
            if (!nf.hit(mouseX, mouseY, 0)) continue;
            nf.field.mouseClicked(mouseX, mouseY, button);
            return;
        }
        if (!confirming && page == Page.SHAPE
            && canvas != null
            && canvas.click(mouseX - left - SIDEBAR - 8, mouseY - top - 36, button)) {
            controls();
            return;
        }
        super.mouseClicked(mouseX, mouseY, button);
        if (mc.currentScreen == this && button == 0) controls();
    }

    @Override
    public void handleMouseInput() {
        super.handleMouseInput();
        if (mc.currentScreen != this || confirming) return;
        int raw = Mouse.getEventDWheel();
        if (raw == 0) return;
        int mx = Mouse.getEventX() * width / mc.displayWidth;
        int my = height - Mouse.getEventY() * height / mc.displayHeight - 1;
        for (int i = 0; i < numFields.size(); i++) {
            var nf = numFields.get(i);
            if (!nf.hit(mx, my, 2)) continue;
            int steps = scroll.steps(2 * i + (isShiftKeyDown() ? 1 : 0), raw);
            if (steps == 0) return;
            var current = editing();
            if (current != null && !commitField(current)) return;
            nf.step.accept(steps);
            focus = -1;
            controls();
            return;
        }
        if (page == Page.SHAPE && canvas != null) {
            int x = mx - left - SIDEBAR - 8;
            int y = my - top - 36;
            var current = canvas.selected();
            if ((worldDraft != null || x >= 0 && x < 240 && y >= 0 && y < 130)
                && (current == Form.ARC || current == Form.RING || current == Form.FRAMELESS)) {
                int steps = scroll.steps(isShiftKeyDown() ? -2 : -1, raw);
                if (steps != 0) {
                    canvas.adjust(steps, isShiftKeyDown());
                    if (worldDraft != null) previewShape();
                    controls();
                }
                return;
            }
        }
        scroll.clear();
    }

    @Override
    protected void mouseClickMove(int x, int y, int button, long elapsed) {
        if (worldDraft != null) return;
        if (page == Page.SHAPE && canvas != null && button == 0) {
            boolean valid = canvas.draft() != null && validSize();
            boolean undo = canvas.canUndo();
            boolean newContour = canvas.canNewContour();
            if (canvas.drag(x - left - SIDEBAR - 8, y - top - 36)) {
                if (valid != (canvas.draft() != null && validSize()) || undo != canvas.canUndo()
                    || newContour != canvas.canNewContour()) controls();
                return;
            }
        }
        super.mouseClickMove(x, y, button, elapsed);
    }

    @Override
    protected void mouseMovedOrUp(int x, int y, int button) {
        if (canvas != null) canvas.release();
        super.mouseMovedOrUp(x, y, button);
    }

    @Override
    protected void actionPerformed(GuiButton button) {
        if (button instanceof Control control) control.action.run();
    }

    @Override
    public void drawScreen(int mouseX, int mouseY, float partialTicks) {
        if (worldDraft != null) {
            drawDraftHint();
            return;
        }
        drawDefaultBackground();
        EditorStyle.window(left, top, WIDTH, HEIGHT);
        // Vertical sidebar divider
        drawRect(left + SIDEBAR, top + 6, left + SIDEBAR + 1, top + HEIGHT - 6, EditorStyle.PANEL_SHADOW);
        drawRect(left + SIDEBAR + 1, top + 6, left + SIDEBAR + 2, top + HEIGHT - 6, EditorStyle.PANEL_LIGHT);

        EditorStyle.emblem(left + 10, top + 10);
        label(text("ui.title"), 26, 12, SIDEBAR - 28, TEXT_DARK);
        String badge = group == null ? text("ui.dimension", mc.thePlayer.dimension) : "#" + PortalEdit.shortId(group);
        EditorStyle.right(fontRendererObj, badge, left + WIDTH - 10, top + 12, confirming ? DANGER_DARK : TEXT_MUTED);
        EditorStyle.divider(left + SIDEBAR + 8, top + 178, CONTENT - 16);

        if (confirming) {
            label(text("ui.removeTitle"), SIDEBAR + 10, 50, CONTENT - 20, DANGER_DARK);
            label(text("ui.removeHint"), SIDEBAR + 10, 66, CONTENT - 20, TEXT_DARK);
            endpoints(92);
        } else {
            switch (page) {
                case PORTAL -> portalPanel();
                case SHAPE -> shapePanel(mouseX, mouseY);
                case WAND -> wandPanel();
                case STATS -> statsPanel();
            }
        }
        for (var nf : numFields) nf.field.drawTextBox();
        super.drawScreen(mouseX, mouseY, partialTicks);
        drawHoverTooltip(mouseX, mouseY);
        GL11.glColor4f(1, 1, 1, 1);
    }

    private void drawDraftHint() {
        var form = canvas.selected();
        String shape = text(form.key());
        if (form == Form.RING || form == Form.ARC || form == Form.CYLINDER || form == Form.FRAMELESS)
            shape += " " + shapeParameter(form);
        String status = draftSpace == null ? text("space.unchecked") : PlacementPreview.status(draftSpace);
        String title = EditorStyle.fit(fontRendererObj, shape + "  ·  " + status, width - 32);
        String hint = text(
            form == Form.RING || form == Form.ARC || form == Form.FRAMELESS ? "shape.draftAdjust" : "shape.draftBack");
        hint = EditorStyle.fit(fontRendererObj, hint, width - 32);
        int w = Math.max(fontRendererObj.getStringWidth(title), fontRendererObj.getStringWidth(hint)) + 16;
        int y = height - 58;
        EditorStyle.panel((width - w) / 2, y, w, 28, draftColor());
        drawCenteredString(fontRendererObj, title, width / 2, y + 5, draftColor());
        drawCenteredString(fontRendererObj, hint, width / 2, y + 15, ICE);
    }

    private void drawHoverTooltip(int mx, int my) {
        var selected = focused();
        if (invalid != null || selected instanceof NumField) {
            var nf = invalid == null ? (NumField) selected : invalid;
            var f = nf.field;
            EditorStyle.focus(f.xPosition - 1, f.yPosition - 1, f.width + 2, f.height + 2);
            String tip = invalid == null ? nf.tip : text("ui.invalidNumber");
            EditorStyle.tooltip(mc, width, height, f.xPosition + f.width / 2, f.yPosition, tip);
            return;
        }
        if (selected instanceof Control c) {
            EditorStyle.focus(c.xPosition, c.yPosition, c.width, c.height);
            EditorStyle.tooltip(mc, width, height, c.xPosition + c.width / 2, c.yPosition, c.tip);
            return;
        }
        if (selected instanceof ShapeCanvas) {
            EditorStyle.focus(left + SIDEBAR + 8, top + 36, 158, 120);
            return;
        }
        for (var obj : buttonList) {
            if (obj instanceof Control c && c.visible
                && mx >= c.xPosition
                && mx < c.xPosition + c.width
                && my >= c.yPosition
                && my < c.yPosition + c.height
                && c.tip != null) {
                EditorStyle.tooltip(mc, width, height, mx, my, c.tip);
                return;
            }
        }
        for (var nf : numFields) {
            if (nf.hit(mx, my, 0)) {
                EditorStyle.tooltip(mc, width, height, mx, my, nf.tip);
                return;
            }
        }
    }

    private void endpoints(int y) {
        var spec = group.primary();
        EditorStyle.well(left + SIDEBAR + 10, top + y - 4, CONTENT - 20, 36);
        fontRendererObj.drawStringWithShadow(
            EditorStyle.fit(
                fontRendererObj,
                text("ui.entry", group.dimension(), PortalReport.point(spec.origin())),
                CONTENT - 30),
            left + SIDEBAR + 16,
            top + y + 1,
            MINT);
        fontRendererObj.drawStringWithShadow(
            EditorStyle.fit(
                fontRendererObj,
                text("ui.exit", spec.targetDimension(), PortalReport.point(spec.exitOrigin())),
                CONTENT - 30),
            left + SIDEBAR + 16,
            top + y + 17,
            GOLD);
    }

    private void portalPanel() {
        int x0 = SIDEBAR + 10;
        if (!selection.editable(group)) {
            label(text(selection.checking() ? "ui.checking" : "ui.readOnly"), x0, 76, CONTENT - 20, GOLD_DARK);
            if (!selection.checking())
                label(text(group.attached() ? "ui.managed" : "ui.noEdit"), x0, 98, CONTENT - 20, TEXT_MUTED);
            return;
        }
        if (frameBound) {
            label(text("ui.bound"), x0, 54, CONTENT - 20, GOLD_DARK);
            endpoints(76);
            label(text("ui.boundHint"), x0, 126, CONTENT - 20, TEXT_MUTED);
            return;
        }
        var spec = group.primary();
        String line = validSize() ? text("ui.route", group.dimension(), spec.targetDimension()) : text("ui.tooLarge");
        label(line, x0, 37, 126, validSize() ? TEXT_DARK : DANGER_DARK);
        label(text("ui.width"), x0, 58, 32, TEXT_DARK);
        label(text("ui.height"), x0 + 114, 58, 34, TEXT_DARK);
        label(text("ui.scale"), x0, 79, 32, TEXT_DARK);
        label("XYZ", x0 + 88, 79, 24, TEXT_DARK);
    }

    private String shapeParameter(Form form) {
        return form == Form.FRAMELESS ? text("shape.range", canvas.parameter())
            : canvas.parameter() + (form == Form.RING ? "%" : "°");
    }

    private void shapePanel(int mouseX, int mouseY) {
        int x0 = SIDEBAR + 8;
        EditorStyle.well(left + x0 - 1, top + 35, 160, 122);
        boolean keyboard = canvas != null && focused() == canvas;
        if (canvas != null) canvas.draw(left + x0, top + 36, mouseX, mouseY, keyboard);
        if (keyboard) {
            String status = canvas.selected() == Form.CYLINDER || canvas.selected() == Form.ARC ? text("shape.turnKeys")
                : text("shape.pointKeys", canvas.coordinates());
            label(status, x0, 164, 158, TEXT_DARK);
        }
        var current = canvas == null ? null : canvas.selected();
        if (current == Form.RING || current == Form.ARC || current == Form.CYLINDER || current == Form.FRAMELESS) {
            String value = shapeParameter(current);
            int w = fontRendererObj.getStringWidth(value);
            fontRendererObj.drawString(value, left + x0 + 200 - w / 2, top + 164, TEXT_DARK);
            return;
        }
        if (current == Form.CUSTOM && !keyboard) {
            boolean invalid = !canvas.drawing() && canvas.count() > 0 && (canvas.preview() == null || !validSize());
            String hint = invalid ? "shape.invalid"
                : canvas.drawing() ? "shape.closePath" : canvas.count() == 0 ? "shape.draw" : "shape.editPath";
            label(
                canvas.count() + "/" + PortalPattern.MAX_POINTS + "  " + text(hint),
                x0,
                164,
                158,
                invalid ? DANGER_DARK : TEXT_DARK);
        }
    }

    private void wandPanel() {
        int x0 = SIDEBAR + 10;
        if (!EditorAccess.allowed()) {
            label(text("ui.readOnly"), x0, 76, CONTENT - 20, GOLD_DARK);
            label(text("ui.noTool"), x0, 98, CONTENT - 20, TEXT_MUTED);
            return;
        }
        if (!state.pending()) {
            if (mode == WandState.Mode.QUICK) {
                label(text("ui.width"), x0, 62, 32, TEXT_DARK);
                label(text("ui.height"), x0 + 114, 62, 32, TEXT_DARK);
            } else {
                label(text(mode.key() + ".title"), x0, 62, CONTENT - 20, TEXT_DARK);
            }
        }
        label(text("ui.snap"), x0, 86, 32, TEXT_DARK);
        if (fineSnapAvailable()) label("1/", x0 + 176, 86, 18, grid > 2 ? GOOD_DARK : TEXT_MUTED);
        if (mode == WandState.Mode.QUICK || mode == WandState.Mode.COPY || state.move() != null) {
            label(text("ui.orient"), x0, 110, 32, TEXT_DARK);
            label("XYZ", x0, 132, 32, TEXT_DARK);
            label("X", x0 + 26, 132, 10, DANGER_DARK);
            label("Y", x0 + 98, 132, 10, GOOD_DARK);
            label("Z", x0 + 170, 132, 10, 0xff2266aa);
            label(text("tip.wheelEdit"), x0, 156, CONTENT - 20, TEXT_MUTED);
        } else if (mode == WandState.Mode.DRAG && state.move() == null) {
            label(
                text(
                    drag.lock()
                        .key() + ".hint"),
                x0,
                156,
                CONTENT - 20,
                TEXT_MUTED);
        } else {
            label(text(mode.key() + ".hint1"), x0, 112, CONTENT - 20, TEXT_DARK);
            label(text(mode.key() + ".hint2"), x0, 126, CONTENT - 20, TEXT_MUTED);
        }
    }

    private void statisticTab(int x, String key, Statistics target) {
        boolean active = target == statistics;
        button(x, 186, 54, key, active ? MINT : MUTED, null, () -> statistics = target).active = active;
    }

    private void statsPanel() {
        int x0 = SIDEBAR + 10;
        var stats = ClientPortals.stats();
        EditorStyle.well(left + x0, top + 48, CONTENT - 20, 120);
        if (statistics == Statistics.TIMINGS) {
            var times = PortalHandoff.frameTimes();
            label(text("ui.timingTitle"), x0, 34, CONTENT - 20, TEXT_MUTED);
            if (times.count() == 0) {
                label(text("ui.noTiming"), x0 + 7, 92, CONTENT - 34, MUTED);
                return;
            }
            statistic(56, "timingCount", Integer.toString(times.count()), ICE);
            statistic(72, "timingLast", PortalReport.milliseconds(times.lastNanos()), MINT);
            statistic(88, "timingConfirm", PortalReport.milliseconds(PortalHandoff.lastConfirmationNanos()), ICE);
            statistic(
                104,
                "timingRender",
                PortalReport.milliseconds(times.lastNanos() - PortalHandoff.lastConfirmationNanos()),
                ICE);
            statistic(120, "timingMedian", PortalReport.milliseconds(times.medianNanos()), MINT);
            statistic(136, "timingP95", PortalReport.milliseconds(times.p95Nanos()), AQUA);
            statistic(152, "timingMax", PortalReport.milliseconds(times.maxNanos()), GOLD);
            return;
        }
        if (statistics == Statistics.TOOLS) {
            label(text("ui.activity"), x0, 34, CONTENT - 20, TEXT_MUTED);
            if (EditorAccess.allowed()) {
                statistic(56, "waitingDoors", Integer.toString(stats.waitingDoors()), ICE);
                statistic(72, "searches", Integer.toString(stats.exitSearches()), GOLD);
                statistic(88, "flights", Integer.toString(stats.projectiles()), AQUA);
            } else {
                label(text("ui.statsRestricted"), x0 + 7, 72, CONTENT - 34, MUTED);
            }
            statistic(104, "activeViews", Integer.toString(PortalRenderer.activeViews()), MINT);
            statistic(120, "particles", Integer.toString(PortalFragments.count()), ICE);
            statistic(
                136,
                "cutMeshes",
                Integer.toString(
                    PortalRenderer.statistics()
                        .cuts()),
                GOLD);
            return;
        }
        if (statistics == Statistics.TERRAIN) {
            var near = PortalRenderer.statistics();
            var far = PortalDistantTerrain.statistics();
            label(text("ui.terrainTitle"), x0, 34, CONTENT - 20, TEXT_MUTED);
            statistic(56, "meshes", Integer.toString(near.sections()), ICE);
            statistic(72, "meshBytes", PortalReport.traffic(near.terrainBytes() + near.cutBytes()), MINT);
            statistic(88, "distantViews", far.visible() + " / " + far.remote(), ICE);
            statistic(104, "distantChunks", Integer.toString(far.farthestChunks()), AQUA);
            statistic(120, "distantQueue", Integer.toString(far.pending()), GOLD);
            statistic(136, "distantBytes", PortalReport.traffic(far.bytes()), MINT);
            return;
        }
        long total = stats.crossings() + stats.denied();
        label(text("ui.session"), x0, 34, CONTENT - 20, TEXT_MUTED);
        if (!EditorAccess.allowed()) {
            label(text("ui.statsRestricted"), x0 + 7, 92, CONTENT - 34, MUTED);
            return;
        }
        statistic(56, "crossings", Long.toString(stats.crossings()), MINT);
        statistic(72, "denied", Long.toString(stats.denied()), GOLD);
        int barW = CONTENT - 34;
        int accepted = total > 0 ? (int) Math.round((double) barW * stats.crossings() / total) : 0;
        drawRect(left + x0 + 7, top + 88, left + x0 + 7 + barW, top + 93, total > 0 ? GOLD : EditorStyle.SLOT_DARK);
        drawRect(left + x0 + 7, top + 88, left + x0 + 7 + accepted, top + 93, MINT);
        statistic(102, "viewers", Integer.toString(stats.viewers()), ICE);
        statistic(118, "chunks", Integer.toString(stats.watchedChunks()), ICE);
        statistic(134, "traffic", PortalReport.traffic(stats.bytesSent()), AQUA);
        statistic(150, "loadQueue", stats.pendingLoads() + " / " + stats.retiringChunks(), GOLD);
    }

    private void statistic(int y, String key, String value, int color) {
        fontRendererObj.drawStringWithShadow(
            EditorStyle.fit(fontRendererObj, text("ui." + key), CONTENT - 78),
            left + SIDEBAR + 17,
            top + y,
            MUTED);
        EditorStyle.rightShadow(fontRendererObj, value, left + WIDTH - 17, top + y, color);
    }

    private void label(String value, int x, int y, int limit, int color) {
        fontRendererObj.drawString(EditorStyle.fit(fontRendererObj, value, limit), left + x, top + y, color);
    }
}
