package dev.immersiveportals.classic.editor;

import static dev.immersiveportals.classic.editor.EditorStyle.AQUA;
import static dev.immersiveportals.classic.editor.EditorStyle.GOLD;
import static dev.immersiveportals.classic.editor.EditorStyle.ICE;
import static dev.immersiveportals.classic.editor.EditorStyle.MINT;
import static dev.immersiveportals.classic.editor.EditorStyle.RED;
import static dev.immersiveportals.classic.editor.EditorStyle.TEXT_DARK;
import static dev.immersiveportals.classic.editor.EditorStyle.TEXT_MUTED;
import static dev.immersiveportals.classic.editor.EditorStyle.text;

import java.util.ArrayList;
import java.util.List;
import java.util.function.IntConsumer;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.settings.GameSettings;
import net.minecraft.item.ItemStack;

import org.lwjgl.input.Keyboard;
import org.lwjgl.input.Mouse;
import org.lwjgl.opengl.GL11;

import cpw.mods.fml.relauncher.Side;
import cpw.mods.fml.relauncher.SideOnly;
import dev.immersiveportals.classic.api.PortalFace;
import dev.immersiveportals.classic.api.PortalGroup;
import dev.immersiveportals.classic.client.DoorControls;
import dev.immersiveportals.classic.core.portal.PortalEdge;
import dev.immersiveportals.classic.core.portal.PortalFlags;
import dev.immersiveportals.classic.editor.EditorHud.GizmoMode;
import dev.immersiveportals.classic.editor.EditorMessage.Action;
import dev.immersiveportals.classic.editor.WandState.Mode;
import dev.immersiveportals.classic.frameless.DoorTool;
import dev.immersiveportals.classic.net.PortalNetwork;

@SideOnly(Side.CLIENT)
public class TunerHudPanel {

    private static final int WIDTH = 178;
    private static final int PAD = 6;
    private static final int HEADER_H = 16;
    private static final String[] AXES = { "X", "Y", "Z" };
    private static final String[] DIMENSIONS = { "W", "H", "WH" };
    private static final int[] AXIS_COLORS = { RED, MINT, AQUA };

    private static int posX = Integer.MIN_VALUE;
    private static int posY = Integer.MIN_VALUE;
    private static boolean dragging;
    private static int dragOffsetX;
    private static int dragOffsetY;
    private static long confirmDeleteUntil;
    private static PortalGroup confirmDelete;
    private static PortalGroup focusedGroup;
    private static boolean pending;
    private static int focus = -1;
    private static int removeControl = -1;
    private static final ToolScroll SCROLL = new ToolScroll();
    private static final EditorSelection SELECTION = new EditorSelection();
    private static int lastX;
    private static int lastY;
    private static int lastH = 120;
    private static final List<Control> CONTROLS = new ArrayList<>();
    private static final List<WheelZone> WHEEL_ZONES = new ArrayList<>();
    private static String hoverTip;

    private record Control(int x, int y, int w, int h, Runnable action, String tip) {

        private boolean hit(int mx, int my) {
            return mx >= x && mx < x + w && my >= y && my < y + h;
        }
    }

    private record WheelZone(int x, int y, int w, int h, IntConsumer change) {

        private boolean hit(int mx, int my) {
            return mx >= x && mx < x + w && my >= y && my < y + h;
        }
    }

    private TunerHudPanel() {}

    public static void draw(Minecraft mc, int screenW, int screenH, int mouseX, int mouseY, boolean interactive,
        WandPreview preview, PlacementSpace space) {
        if (mc.thePlayer == null || preview == null) return;
        ItemStack stack = mc.thePlayer.getHeldItem();
        if (!DoorTool.isTuner(stack)) return;
        var state = preview.state();
        var target = state.pending() ? null : preview.target();
        boolean warn = preview.warning() || space != null && !space.clear() && !state.pending();

        var notice = DoorControls.tunerNotification();
        var pairing = state.pending() ? null : DoorTool.pairing(stack);
        var first = pairing == null ? null : DoorTool.savedSite(stack);
        int noticeHeight = first != null ? 33 : notice == null ? 0 : 11;
        int height = HEADER_H + 6 + 15 * 5 + 6 + noticeHeight;
        if (state.pending()) height += 38;
        else if (target != null) height += 44;
        else height += 14;
        height += 13;
        if (!EditorAccess.allowed()) height = HEADER_H + 36;

        if (posX == Integer.MIN_VALUE || posY == Integer.MIN_VALUE) {
            posX = screenW - WIDTH - 8;
            posY = Math.max(10, (screenH - height) / 2);
        }
        posX = Math.max(4, Math.min(screenW - WIDTH - 4, posX));
        posY = Math.max(4, Math.min(screenH - height - 4, posY));
        lastX = posX;
        lastY = posY;
        lastH = height;

        hoverTip = null;
        if (interactive) {
            var group = target == null ? null : target.group();
            if (group != focusedGroup || state.pending() != pending) {
                close();
                focusedGroup = group;
                pending = state.pending();
            }
            if (Minecraft.getSystemTime() >= confirmDeleteUntil) confirmDelete = null;
            CONTROLS.clear();
            WHEEL_ZONES.clear();
            removeControl = -1;
        }

        int x = posX;
        int y = posY;
        EditorStyle.window(x, y, WIDTH, height);
        var font = mc.fontRenderer;

        // Compact header bar
        EditorStyle.divider(x + 4, y + HEADER_H, WIDTH - 8);
        String title = (interactive ? ":: " : "") + text("tuner.hudTitle");
        font.drawString(EditorStyle.fit(font, title, WIDTH - 46), x + PAD, y + 5, interactive ? 0xff1a4a7a : TEXT_DARK);
        button(
            mc,
            x + WIDTH - PAD - 30,
            y + 2,
            30,
            12,
            text("tuner.guiBtn"),
            mouseX,
            mouseY,
            interactive,
            false,
            false,
            AQUA,
            text("tip.openGui"),
            () -> mc.displayGuiScreen(new EditorScreen(state, target, target == null)));

        int rowY = y + HEADER_H + 4;
        int innerW = WIDTH - PAD * 2;
        int lblW = 32;
        int valX = x + PAD + lblW;
        int valW = innerW - lblW;

        if (!EditorAccess.allowed()) {
            font.drawString(EditorStyle.fit(font, text("ui.readOnly"), innerW), x + PAD, rowY, TEXT_DARK);
            font.drawString(EditorStyle.fit(font, text("ui.noTool"), innerW), x + PAD, rowY + 13, TEXT_MUTED);
            GL11.glColor4f(1, 1, 1, 1);
            return;
        }

        int halfVal = (valW - 3) / 2;
        label(mc, x + PAD, rowY, lblW, text("ui.mode"));
        stepper(
            mc,
            valX,
            rowY,
            halfVal,
            text(
                state.mode()
                    .key()),
            mouseX,
            mouseY,
            interactive,
            text(state.pending() ? "tuner.modeSwitch" : "tip.mode"),
            delta -> stepMode(EditorHud.state(mc), delta));
        stepper(
            mc,
            valX + halfVal + 3,
            rowY,
            valW - halfVal - 3,
            text(WandState.snapKey(state.activeGrid()), state.activeGrid()),
            mouseX,
            mouseY,
            interactive,
            state.mode() != Mode.QUICK && state.move() == null && EditorAccess.supported() ? text("tip.snapPrecision")
                : text("tip.snap"),
            delta -> stepGrid(EditorHud.state(mc), delta));
        rowY += 15;

        label(mc, x + PAD, rowY, lblW, text("ui.size"));
        int orientW = 18;
        int sizeW = (valW - orientW - 4) / 2;
        for (int i = 0; i < 2; i++) {
            int axis = i;
            String value = PortalReport.number(i == 0 ? state.previewWidth() : state.previewHeight());
            String tip = text(state.pending() ? "tuner.sizeLocked" : i == 0 ? "tip.width" : "tip.height");
            stepper(
                mc,
                valX + i * (sizeW + 2),
                rowY,
                sizeW,
                value,
                mouseX,
                mouseY,
                interactive,
                tip,
                state.pending() ? null : delta -> EditorHud.resize(EditorHud.state(mc), axis, sizeStep(delta)));
        }
        button(
            mc,
            valX + sizeW * 2 + 4,
            rowY,
            orientW,
            12,
            state.flat() ? "F" : "U",
            mouseX,
            mouseY,
            interactive,
            state.flat(),
            false,
            MINT,
            text("tip.orient"),
            () -> toggleOrientation(EditorHud.state(mc)));
        rowY += 15;

        int aW = (valW - 4) / 3;
        var mode = EditorHud.gizmoMode();
        var axisNames = mode == GizmoMode.SCALE ? DIMENSIONS : AXES;
        label(mc, x + PAD, rowY, lblW, text(switch (mode) {
            case MOVE -> "ui.offset";
            case ROTATE -> "ui.rot";
            case SCALE -> "ui.scale";
        }));
        for (int i = 0; i < 3; i++) {
            int axis = i;
            String name = axisNames[i];
            String value;
            String tip;
            IntConsumer change;
            switch (mode) {
                case MOVE -> {
                    double offset = i == 0 ? EditorHud.placementOffX()
                        : i == 1 ? EditorHud.placementOffY() : EditorHud.placementOffZ();
                    value = name + PortalReport.number(offset);
                    tip = text("tip.offsetAxis");
                    change = delta -> EditorHud
                        .stepPlacementOffset(axis, delta * (GuiScreen.isShiftKeyDown() ? .125 : .25));
                }
                case ROTATE -> {
                    int angle = i == 0 ? EditorHud.placementRotX()
                        : i == 1 ? EditorHud.placementYaw() : EditorHud.placementRotZ();
                    value = name + angle;
                    tip = text("tip.rot" + name);
                    change = delta -> EditorHud.stepPlacementAxis(axis, delta * 15);
                }
                default -> {
                    value = name;
                    tip = text(state.pending() ? "tuner.sizeLocked" : "tip.gizmoScale");
                    change = state.pending() ? null
                        : delta -> EditorHud.resize(EditorHud.state(mc), axis, sizeStep(delta));
                }
            }
            stepper(
                mc,
                valX + (aW + 2) * i,
                rowY,
                i == 2 ? valW - (aW + 2) * 2 : aW,
                value,
                mouseX,
                mouseY,
                interactive,
                tip,
                change);
        }
        rowY += 15;

        // Row 4: Gizmo mode selector (Move / Rotate / Scale)
        label(mc, x + PAD, rowY, lblW, text("ui.gizmo"));
        int gmW = (valW - 4) / 3;
        button(
            mc,
            valX,
            rowY,
            gmW,
            12,
            text("gizmo.move"),
            mouseX,
            mouseY,
            interactive,
            mode == GizmoMode.MOVE,
            false,
            MINT,
            text("tip.gizmoMove"),
            () -> EditorHud.setGizmoMode(EditorHud.GizmoMode.MOVE));
        button(
            mc,
            valX + gmW + 2,
            rowY,
            gmW,
            12,
            text("gizmo.rotate"),
            mouseX,
            mouseY,
            interactive,
            mode == GizmoMode.ROTATE,
            false,
            AQUA,
            text("tip.gizmoRotate"),
            () -> EditorHud.setGizmoMode(EditorHud.GizmoMode.ROTATE));
        button(
            mc,
            valX + (gmW + 2) * 2,
            rowY,
            valW - (gmW + 2) * 2,
            12,
            text("gizmo.scale"),
            mouseX,
            mouseY,
            interactive,
            mode == GizmoMode.SCALE,
            false,
            GOLD,
            text("tip.gizmoScale"),
            () -> EditorHud.setGizmoMode(EditorHud.GizmoMode.SCALE));
        rowY += 15;

        // Row 5: Gizmo axis selector + reset
        label(mc, x + PAD, rowY, lblW, text("ui.axis"));
        int gx = valX;
        int gw = 26;
        for (int a = 0; a < 3; a++) {
            final int axis = a;
            button(
                mc,
                gx,
                rowY,
                gw,
                12,
                axisNames[a],
                mouseX,
                mouseY,
                interactive,
                EditorHud.gizmoAxis() == a,
                false,
                AXIS_COLORS[a],
                text(mode == GizmoMode.SCALE ? "tip.gizmoScaleAxis" : "tip.gizmoAxis"),
                () -> EditorHud.setGizmoAxis(axis));
            gx += gw + 2;
        }
        button(
            mc,
            gx,
            rowY,
            x + WIDTH - PAD - gx,
            12,
            text("ui.reset"),
            mouseX,
            mouseY,
            interactive,
            false,
            false,
            GOLD,
            text("tip.resetRot"),
            EditorHud::resetPlacementYaw);
        rowY += 15;

        EditorStyle.divider(x + 4, rowY + 1, WIDTH - 8);
        rowY += 5;

        // Context area
        if (state.pending()) {
            font.drawString(
                EditorStyle.fit(font, preview.prompt(), innerW),
                x + PAD,
                rowY,
                preview.warning() ? 0xffaa0000 : 0xff8a4a00);
            rowY += 11;
            String detail = preview.dimensions();
            if (!preview.warning() && space != null && !space.clear()) {
                detail = preview.ignoresBlocks() ? text("hud.ignoreBlocks") : PlacementPreview.status(space);
            }
            font.drawString(EditorStyle.fit(font, detail, innerW), x + PAD, rowY, TEXT_DARK);
            rowY += 11;
            int half = (innerW - 4) / 2;
            button(
                mc,
                x + PAD,
                rowY,
                half,
                12,
                text("tuner.undo"),
                mouseX,
                mouseY,
                interactive,
                false,
                false,
                GOLD,
                text("tip.undo"),
                () -> PortalNetwork.sendToServer(new EditorMessage(Action.UNDO, state, null)));
            button(
                mc,
                x + PAD + half + 4,
                rowY,
                half,
                12,
                text("ui.cancel"),
                mouseX,
                mouseY,
                interactive,
                false,
                true,
                RED,
                text("tip.cancel"),
                () -> PortalNetwork.sendToServer(new EditorMessage(Action.CANCEL, state, null)));
        } else if (target != null && (target.group()
            .attached() || interactive && !SELECTION.editable(target.group()))) {
                String titleKey = SELECTION.checking() ? "ui.checking" : "ui.readOnly";
                font.drawString(EditorStyle.fit(font, text(titleKey), innerW), x + PAD, rowY, TEXT_DARK);
                if (!SELECTION.checking()) {
                    String hint = text(
                        target.group()
                            .attached() ? "ui.managed" : "ui.noEdit");
                    font.drawString(EditorStyle.fit(font, hint, innerW), x + PAD, rowY + 13, TEXT_MUTED);
                }
            } else if (target != null) {
                var group = target.group();
                var portal = target.portal();
                var bounds = portal.shape()
                    .bounds();
                boolean frameless = EditorHud.canTune(mc.thePlayer, target);
                String summary = "#" + PortalEdit.shortId(group)
                    + " "
                    + PortalReport.number(bounds.width())
                    + "x"
                    + PortalReport.number(bounds.height())
                    + " D"
                    + group.dimension()
                    + "->"
                    + group.primary()
                        .targetDimension();
                if (!interactive && preview.warning()) {
                    summary = preview.prompt();
                } else if (!interactive && (group.primary()
                    .flags() & (PortalFlags.FRAME_BOUND | PortalFlags.MIRROR)) == 0) {
                        String prompt = frameless && state.mode() == Mode.QUICK ? text("hud.tune") : preview.prompt();
                        summary = prompt + "  " + summary;
                    }
                font.drawString(
                    EditorStyle.fit(font, summary, innerW),
                    x + PAD,
                    rowY,
                    !interactive && preview.warning() ? 0xffaa0000 : TEXT_DARK);
                rowY += 11;

                int tW = (innerW - 6) / 4;
                boolean twoWay = group.twoWay();
                boolean twoSided = group.twoSided();
                int flags = group.primary()
                    .flags();
                var edge = PortalEdge.of(flags);
                boolean flow = group.primary()
                    .hasFlag(PortalFlags.EDGE_FLOW);
                boolean bound = group.primary()
                    .hasFlag(PortalFlags.FRAME_BOUND);
                boolean mirror = PortalFlags.has(flags, PortalFlags.MIRROR);
                if (bound) {
                    font.drawString(EditorStyle.fit(font, text("ui.boundHint"), innerW), x + PAD, rowY + 2, TEXT_MUTED);
                } else {
                    button(
                        mc,
                        x + PAD,
                        rowY,
                        tW,
                        12,
                        text("tuner.twoWay"),
                        mouseX,
                        mouseY,
                        interactive,
                        twoWay,
                        false,
                        MINT,
                        text(mirror ? "error.mirrorTravel" : "tip.twoWay"),
                        mirror ? null : () -> updateGroup(state, target, flags, !twoWay, twoSided));
                    button(
                        mc,
                        x + PAD + tW + 2,
                        rowY,
                        tW,
                        12,
                        text("tuner.twoSided"),
                        mouseX,
                        mouseY,
                        interactive,
                        twoSided,
                        false,
                        MINT,
                        text("tip.twoSided"),
                        () -> updateGroup(state, target, flags, twoWay, !twoSided));
                    button(
                        mc,
                        x + PAD + (tW + 2) * 2,
                        rowY,
                        tW,
                        12,
                        text(edge.key()),
                        mouseX,
                        mouseY,
                        interactive,
                        edge != PortalEdge.OFF,
                        false,
                        GOLD,
                        text("tip.edge"),
                        () -> {
                            var edges = PortalEdge.values();
                            var next = edges[(edge.ordinal() + 1) % edges.length];
                            updateGroup(state, target, next.apply(flags), twoWay, twoSided);
                        });
                    button(
                        mc,
                        x + PAD + (tW + 2) * 3,
                        rowY,
                        innerW - (tW + 2) * 3,
                        12,
                        text("ui.flow"),
                        mouseX,
                        mouseY,
                        interactive,
                        flow,
                        false,
                        AQUA,
                        text("tip.flow"),
                        () -> updateGroup(state, target, flags ^ PortalFlags.EDGE_FLOW, twoWay, twoSided));
                }
                rowY += 15;

                boolean confirming = interactive && confirmDelete == group;
                int cols = frameless ? 3 : 2;
                int actW = (innerW - (cols - 1) * 3) / cols;
                int ax = x + PAD;
                if (frameless) {
                    button(
                        mc,
                        ax,
                        rowY,
                        actW,
                        12,
                        text("tuner.tuneBtn"),
                        mouseX,
                        mouseY,
                        interactive,
                        false,
                        false,
                        AQUA,
                        text("tip.tune"),
                        () -> {
                            mc.displayGuiScreen(null);
                            DoorControls.tune(mc.thePlayer);
                        });
                    ax += actW + 3;
                }
                button(
                    mc,
                    ax,
                    rowY,
                    actW,
                    12,
                    text("ui.move"),
                    mouseX,
                    mouseY,
                    interactive,
                    false,
                    false,
                    AQUA,
                    text(bound ? "ui.boundHint" : "tip.move"),
                    bound ? null
                        : () -> PortalNetwork.sendToServer(
                            new EditorMessage(Action.MOVE, state, group).exit(PortalAnchor.atExit(target.role()))));
                ax += actW + 3;
                if (interactive) removeControl = CONTROLS.size();
                button(
                    mc,
                    ax,
                    rowY,
                    x + WIDTH - PAD - ax,
                    12,
                    text(confirming ? "door.confirmRemove" : "ui.remove"),
                    mouseX,
                    mouseY,
                    interactive,
                    false,
                    true,
                    RED,
                    text(confirming ? "door.confirm" : "tip.remove"),
                    () -> {
                        if (confirmDelete == group && Minecraft.getSystemTime() < confirmDeleteUntil) {
                            confirmDelete = null;
                            PortalNetwork.sendToServer(new EditorMessage(Action.DELETE, state, group));
                        } else {
                            confirmDelete = group;
                            confirmDeleteUntil = Minecraft.getSystemTime() + 3000L;
                        }
                    });
            } else {
                String status = preview.warning() || space == null ? preview.prompt() : PlacementPreview.status(space);
                font.drawString(EditorStyle.fit(font, status, innerW), x + PAD, rowY, warn ? 0xffaa0000 : TEXT_MUTED);
            }

        if (noticeHeight > 0) {
            int lineY = y + height - 10 - noticeHeight;
            String message = notice != null ? notice
                : text(
                    "door.selection",
                    pairing.toString()
                        .substring(0, 8),
                    first.dimension(),
                    first.x(),
                    first.y(),
                    first.z());
            font.drawString(EditorStyle.fit(font, message, innerW), x + PAD, lineY, TEXT_DARK);
            if (first != null) {
                font.drawString(EditorStyle.fit(font, text("tuner.pairHint"), innerW), x + PAD, lineY + 11, TEXT_MUTED);
                font.drawString(
                    EditorStyle.fit(font, text("tuner.pairClear"), innerW),
                    x + PAD,
                    lineY + 22,
                    TEXT_MUTED);
            }
            if (interactive && mouseX >= x && mouseX < x + WIDTH && mouseY >= lineY && mouseY < lineY + 10)
                hoverTip = message;
        }
        String keyLabel = keyName();
        String footer = interactive ? text("tuner.hudActive", keyLabel)
            : (EditorHud.TOGGLE_HUD_KEY.getKeyCode() == Keyboard.KEY_NONE ? text("tuner.hudUnbound")
                : text("tuner.hudHint", keyLabel));
        font.drawString(EditorStyle.fit(font, footer, innerW), x + PAD, y + height - 10, TEXT_MUTED);

        if (interactive && !dragging) {
            if (focus >= CONTROLS.size()) focus = -1;
            if (focus >= 0) {
                var control = CONTROLS.get(focus);
                EditorStyle.focus(control.x(), control.y(), control.w(), control.h());
                EditorStyle.tooltip(mc, screenW, screenH, control.x() + control.w() / 2, control.y(), control.tip());
            } else if (hoverTip != null) {
                EditorStyle.tooltip(mc, screenW, screenH, mouseX, mouseY, hoverTip);
            } else if (mouseX >= x && mouseX < x + WIDTH && mouseY >= y && mouseY < y + HEADER_H) {
                EditorStyle.tooltip(mc, screenW, screenH, mouseX, mouseY, text("tuner.keys"));
            }
        }
        GL11.glColor4f(1, 1, 1, 1);
    }

    public static void tick(int slot) {
        SELECTION.tick(focusedGroup, slot);
    }

    public static void access(long token, boolean selected) {
        if (SELECTION.receive(token, selected)) clearControls();
    }

    public static void close() {
        SELECTION.clear();
        focusedGroup = null;
        clearControls();
    }

    private static void clearControls() {
        dragging = false;
        focus = -1;
        confirmDelete = null;
        removeControl = -1;
        SCROLL.clear();
        CONTROLS.clear();
        WHEEL_ZONES.clear();
        hoverTip = null;
    }

    private static void activate(int index) {
        if (index != removeControl) confirmDelete = null;
        SCROLL.clear();
        var mc = Minecraft.getMinecraft();
        if (mc.thePlayer == null || !DoorTool.isTuner(mc.thePlayer.getHeldItem())) return;
        mc.thePlayer.playSound("random.click", 0.28F, 1.1F);
        CONTROLS.get(index)
            .action()
            .run();
    }

    public static void keyPressed(int key, boolean shift, boolean ctrl) {
        if (CONTROLS.isEmpty()) return;
        int dx = key == Keyboard.KEY_LEFT ? -1 : key == Keyboard.KEY_RIGHT ? 1 : 0;
        int dy = key == Keyboard.KEY_UP ? -1 : key == Keyboard.KEY_DOWN ? 1 : 0;
        if (ctrl && (dx != 0 || dy != 0)) {
            dragging = false;
            posX += dx * (shift ? 1 : 8);
            posY += dy * (shift ? 1 : 8);
            confirmDelete = null;
            return;
        }
        if (key == Keyboard.KEY_TAB || dx != 0 || dy != 0) {
            confirmDelete = null;
            dragging = false;
            SCROLL.clear();
            int direction = key == Keyboard.KEY_TAB ? (shift ? -1 : 1) : dx + dy;
            if (focus < 0 || focus >= CONTROLS.size()) focus = direction > 0 ? 0 : CONTROLS.size() - 1;
            else if (dy != 0) focus = adjacentRow(dy);
            else focus = Math.floorMod(focus + direction, CONTROLS.size());
        } else if ((key == Keyboard.KEY_RETURN || key == Keyboard.KEY_NUMPADENTER || key == Keyboard.KEY_SPACE)
            && !Keyboard.isRepeatEvent()
            && focus >= 0
            && focus < CONTROLS.size()) {
                activate(focus);
            }
    }

    private static int adjacentRow(int direction) {
        var current = CONTROLS.get(focus);
        int best = focus;
        int nearest = Integer.MAX_VALUE;
        for (int i = 0; i < CONTROLS.size(); i++) {
            var next = CONTROLS.get(i);
            int dy = (next.y() - current.y()) * direction;
            if (dy <= 0) continue;
            int dx = next.x() + next.w() / 2 - current.x() - current.w() / 2;
            int distance = dy * WIDTH + Math.abs(dx);
            if (distance < nearest) {
                nearest = distance;
                best = i;
            }
        }
        return best;
    }

    public static boolean mouseClicked(int mx, int my, int button) {
        focus = -1;
        if (button == 0) {
            for (int i = 0; i < CONTROLS.size(); i++) {
                if (CONTROLS.get(i)
                    .hit(mx, my)) {
                    activate(i);
                    return true;
                }
            }
        }
        confirmDelete = null;
        if (button != 0) return false;
        if (mx >= lastX && mx < lastX + WIDTH && my >= lastY && my < lastY + HEADER_H) {
            dragging = true;
            dragOffsetX = mx - posX;
            dragOffsetY = my - posY;
            return true;
        }
        return mx >= lastX && mx < lastX + WIDTH && my >= lastY && my < lastY + lastH;
    }

    public static boolean mouseWheel(int mx, int my, int delta) {
        if (delta == 0) return false;
        focus = -1;
        confirmDelete = null;
        for (int i = 0; i < WHEEL_ZONES.size(); i++) {
            var zone = WHEEL_ZONES.get(i);
            if (!zone.hit(mx, my)) continue;
            int steps = SCROLL.steps(i * 2 + (GuiScreen.isShiftKeyDown() ? 1 : 0), delta);
            if (steps != 0) {
                Minecraft.getMinecraft().thePlayer.playSound("random.click", 0.24F, steps > 0 ? 1.2F : 0.95F);
                zone.change()
                    .accept(steps);
            }
            return true;
        }
        SCROLL.clear();
        return false;
    }

    public static void updateDrag(int mx, int my) {
        if (!dragging) return;
        if (!Mouse.isButtonDown(0)) {
            dragging = false;
            return;
        }
        posX = mx - dragOffsetX;
        posY = my - dragOffsetY;
    }

    public static void mouseDragged(int mx, int my) {
        if (!dragging) return;
        posX = mx - dragOffsetX;
        posY = my - dragOffsetY;
    }

    public static void mouseReleased() {
        dragging = false;
    }

    private static String keyName() {
        int code = EditorHud.TOGGLE_HUD_KEY.getKeyCode();
        if (code == Keyboard.KEY_NONE) return "ESC";
        return GameSettings.getKeyDisplayString(code);
    }

    private static void label(Minecraft mc, int x, int y, int width, String text) {
        mc.fontRenderer.drawString(EditorStyle.fit(mc.fontRenderer, text, width - 2), x, y + 2, TEXT_DARK);
    }

    private static double sizeStep(int delta) {
        return delta * (GuiScreen.isShiftKeyDown() ? .25 : .5);
    }

    private static void stepMode(WandState state, int delta) {
        var modes = Mode.values();
        var next = modes[Math.floorMod(
            state.mode()
                .ordinal() + delta,
            modes.length)];
        EditorHud.configure(state, state.width(), state.height(), state.flat(), next, state.grid(), state.drag());
    }

    private static void stepGrid(WandState state, int delta) {
        int grid = WandState.nextGrid(state.activeGrid(), delta);
        EditorHud.configure(state, state.width(), state.height(), state.flat(), state.mode(), grid, state.drag());
    }

    private static void toggleOrientation(WandState state) {
        EditorHud
            .configure(state, state.width(), state.height(), !state.flat(), state.mode(), state.grid(), state.drag());
    }

    private static void updateGroup(WandState state, PortalFace face, int flags, boolean twoWay, boolean twoSided) {
        var spec = face.group()
            .primary();
        var bounds = spec.shape()
            .bounds();
        PortalNetwork.sendToServer(
            new EditorMessage(Action.UPDATE, state, face.group()).settings(bounds.width(), bounds.height(), false)
                .properties(spec.scale(), 0, flags, twoWay, twoSided));
    }

    private static void stepper(Minecraft mc, int x, int y, int w, String label, int mx, int my, boolean interactive,
        String tip, IntConsumer change) {
        int arrowW = w < 48 ? 8 : 10;
        int midX = x + arrowW + 1;
        int midW = Math.max(6, w - arrowW * 2 - 2);
        String display = label;
        if (w < 48 && !label.isEmpty()
            && "XYZ".indexOf(label.charAt(0)) >= 0
            && mc.fontRenderer.getStringWidth(label) > midW - 2) {
            display = label.substring(1);
        }
        String fit = EditorStyle.fit(mc.fontRenderer, display, midW - 2);
        if (!fit.equals(label)) tip = label + "\n" + tip;
        button(
            mc,
            x,
            y,
            arrowW,
            12,
            "<",
            mx,
            my,
            interactive,
            false,
            false,
            AQUA,
            tip,
            change == null ? null : () -> change.accept(-1));
        button(
            mc,
            x + w - arrowW,
            y,
            arrowW,
            12,
            ">",
            mx,
            my,
            interactive,
            false,
            false,
            AQUA,
            tip,
            change == null ? null : () -> change.accept(1));
        EditorStyle.well(midX, y, midW, 12);
        mc.fontRenderer.drawStringWithShadow(fit, midX + (midW - mc.fontRenderer.getStringWidth(fit)) / 2, y + 2, ICE);
        if (interactive) {
            if (change != null) WHEEL_ZONES.add(new WheelZone(x, y, w, 12, change));
            if (mx >= midX && mx < midX + midW && my >= y && my < y + 12) hoverTip = tip;
        }
    }

    private static void button(Minecraft mc, int x, int y, int w, int h, String label, int mx, int my,
        boolean interactive, boolean active, boolean danger, int accent, String tip, Runnable action) {
        boolean hover = interactive && mx >= x && mx < x + w && my >= y && my < y + h;
        if (hover && tip != null) hoverTip = tip;
        EditorStyle.button(x, y, w, h, action != null, hover && action != null, active, accent);
        String fit = EditorStyle.fit(mc.fontRenderer, label, w - 2);
        int ink = action == null ? EditorStyle.MUTED
            : danger ? (hover ? 0xffffaaaa : 0xffff7777) : (hover ? 0xffffffa0 : active ? 0xffffffff : 0xffe0e0e0);
        mc.fontRenderer
            .drawStringWithShadow(fit, x + (w - mc.fontRenderer.getStringWidth(fit)) / 2, y + (h - 8) / 2, ink);
        if (interactive && action != null) CONTROLS.add(new Control(x, y, w, h, action, tip));
    }
}
