package dev.immersiveportals.classic.editor;

import static dev.immersiveportals.classic.editor.EditorStyle.MINT;
import static dev.immersiveportals.classic.editor.EditorStyle.MUTED;
import static dev.immersiveportals.classic.editor.EditorStyle.TEXT_DARK;
import static dev.immersiveportals.classic.editor.EditorStyle.text;

import java.util.ArrayList;
import java.util.List;
import java.util.function.DoubleUnaryOperator;
import java.util.function.IntUnaryOperator;

import net.minecraft.client.gui.GuiButton;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.gui.GuiTextField;
import net.minecraft.item.ItemStack;

import org.lwjgl.input.Keyboard;
import org.lwjgl.input.Mouse;
import org.lwjgl.opengl.GL11;

import cpw.mods.fml.relauncher.Side;
import cpw.mods.fml.relauncher.SideOnly;
import dev.immersiveportals.classic.client.DoorControls;
import dev.immersiveportals.classic.config.PortalConfig;
import dev.immersiveportals.classic.editor.EditorStyle.Control;
import dev.immersiveportals.classic.frameless.DoorPlacement;
import dev.immersiveportals.classic.frameless.DoorSettings;
import dev.immersiveportals.classic.frameless.DoorTool;
import dev.immersiveportals.classic.frameless.DoorTool.Kind;

@SideOnly(Side.CLIENT)
public class DoorToolScreen extends GuiScreen {

    private static final int WIDTH = 262;
    private static final int HEIGHT = 204;
    private final Kind kind;
    private final DoorSettings settings;
    private final DoorPlacement placement;
    private final int range;
    private final boolean locked;
    private final List<NumberBox> fields = new ArrayList<>();
    private List<NumberBox> activeFields;
    private final Control[] presets = new Control[3];
    private final ToolScroll scroll = new ToolScroll();
    private int slot = -1;
    private int left;
    private int top;
    private int grid;
    private boolean floating;
    private Control surfaceMode;
    private Control floatingMode;
    private NumberBox distance;
    private NumberBox yaw;
    private NumberBox pitch;
    private NumberBox roll;
    private NumberBox divisions;
    private NumberBox span;
    private NumberBox rise;
    private NumberBox reach;
    private Control save;

    private record NumberBox(GuiTextField input, String tip, DoubleUnaryOperator clamp, double step, double initial) {

        private boolean hit(int x, int y) {
            return x >= input.xPosition && x < input.xPosition + input.width
                && y >= input.yPosition
                && y < input.yPosition + input.height;
        }

        private double value() {
            try {
                return Double.parseDouble(input.getText());
            } catch (NumberFormatException ignored) {
                return Double.NaN;
            }
        }

        private boolean valid() {
            double value = value();
            return Double.isFinite(value) && clamp.applyAsDouble(value) == value;
        }

        private double setting() {
            return valid() ? value() : initial;
        }
    }

    public DoorToolScreen(ItemStack stack) {
        var tool = (DoorTool) stack.getItem();
        kind = tool.kind();
        locked = kind == Kind.LAUNCHER && DoorTool.selected(stack) != null;
        settings = tool.settings(stack);
        placement = DoorTool.floating(stack);
        floating = placement.enabled();
        grid = DoorTool.grid(stack);
        range = kind == Kind.LAUNCHER ? DoorTool.launcherRange(stack) : 0;
    }

    @Override
    public boolean doesGuiPauseGame() {
        return false;
    }

    @Override
    public void initGui() {
        Keyboard.enableRepeatEvents(true);
        if (slot < 0) slot = mc.thePlayer.inventory.currentItem;
        left = (width - WIDTH) / 2;
        top = (height - HEIGHT) / 2;
        scroll.clear();
        buttonList.clear();
        var draft = fields.stream()
            .map(field -> field.input.getText())
            .toList();
        fields.clear();
        for (int i = 0; i < presets.length; i++) {
            int preset = i;
            presets[i] = button(47 + 48 * i, 32, 45, text(WandState.snapKey(i)), MINT, text("tip.snap"), () -> {
                grid = preset;
                divisions.input.setText("");
            });
        }
        divisions = number(
            210,
            33,
            grid > 2 ? grid : 0,
            text("tip.fineGrid", WandState.MAX_DIVISIONS),
            WandState::fineGrid,
            1);
        if (!locked) {
            span = number(48, 60, settings.width(), text("tool.width"), v -> resize(v, settings.height()).width(), 2);
            rise = number(
                131,
                60,
                settings.height(),
                text("tool.height"),
                v -> resize(settings.width(), v).height(),
                1);
        }
        if (kind == Kind.LAUNCHER) {
            reach = number(
                210,
                60,
                range,
                text("tool.rangeTip", PortalConfig.launcherMaxRange),
                DoorTool::limitRange,
                8);
        }
        surfaceMode = button(47, 86, 100, text("tool.surface"), MINT, null, () -> floating = false);
        floatingMode = button(
            150,
            86,
            100,
            text("tool.floating"),
            MINT,
            text("tool.floatingTip"),
            () -> floating = true);
        distance = decimal(
            12,
            placement.distance(),
            text("tool.distanceTip", DoorPlacement.MAX_DISTANCE),
            v -> Math.max(1, Math.min(DoorPlacement.MAX_DISTANCE, v)),
            .25);
        yaw = angle(73, placement.yaw(), "tip.rotY");
        pitch = angle(134, placement.pitch(), "tip.rotX");
        roll = angle(195, placement.roll(), "tip.rotZ");
        for (int i = 0; i < draft.size(); i++) fields.get(i).input.setText(draft.get(i));
        button(12, 174, 116, text("ui.cancel"), MUTED, null, () -> mc.displayGuiScreen(null));
        save = button(134, 174, 116, text("ui.save"), MINT, null, this::save);
        refresh();
    }

    private DoorSettings resize(int width, int height) {
        return new DoorSettings(width, height, settings.range(), settings.pair(), settings.border());
    }

    private Control button(int x, int y, int w, String label, int color, String tip, Runnable action) {
        var control = new Control(buttonList.size(), left + x, top + y, w, label, color, tip, action);
        buttonList.add(control);
        return control;
    }

    private NumberBox number(int x, int y, int value, String tip, IntUnaryOperator clamp, int step) {
        var field = number(x, y, 40, value, tip, v -> clamp.applyAsInt((int) v), step);
        field.input.setMaxStringLength(3);
        if (value == 0) field.input.setText("");
        return field;
    }

    private NumberBox angle(int x, double value, String tip) {
        return decimal(x, value, text(tip), v -> Math.max(-180, Math.min(180, v)), 5);
    }

    private NumberBox decimal(int x, double value, String tip, DoubleUnaryOperator clamp, double step) {
        return number(x, 126, 55, value, tip, clamp, step);
    }

    private NumberBox number(int x, int y, int width, double value, String tip, DoubleUnaryOperator clamp,
        double step) {
        var input = new GuiTextField(fontRendererObj, left + x, top + y, width, 16);
        input.setText(PortalReport.number(value));
        var field = new NumberBox(input, tip, clamp, step, value);
        fields.add(field);
        return field;
    }

    private void refresh() {
        surfaceMode.active = !floating;
        floatingMode.active = floating;
        activeFields = floating ? fields : fields.subList(0, fields.indexOf(distance));
        boolean fine = !divisions.input.getText()
            .isEmpty();
        for (int i = 0; i < presets.length; i++) presets[i].active = !fine && grid == i;
        save.enabled = EditorAccess.allowed();
        for (var field : activeFields) {
            boolean valid = field == divisions && !fine && grid <= 2 || field.valid();
            field.input.setTextColor(valid ? EditorStyle.ICE : EditorStyle.RED);
            if (!valid) save.enabled = false;
        }
    }

    private boolean holdingTool() {
        var tool = DoorTool.held(mc.thePlayer);
        return tool != null && tool.kind() == kind && mc.thePlayer.inventory.currentItem == slot;
    }

    private void save() {
        if (!save.enabled || !holdingTool()) return;
        int snap = divisions.input.getText()
            .isEmpty() ? grid : (int) divisions.value();
        var size = locked ? settings : resize((int) span.value(), (int) rise.value());
        var next = new DoorPlacement(floating, distance.setting(), yaw.setting(), pitch.setting(), roll.setting());
        DoorControls.configure(snap, size, reach == null ? 0 : (int) reach.value(), next);
        mc.displayGuiScreen(null);
    }

    @Override
    public void updateScreen() {
        if (!holdingTool() || !EditorAccess.allowed()) {
            mc.displayGuiScreen(null);
            return;
        }
        for (var field : activeFields) field.input.updateCursorCounter();
    }

    @Override
    public void onGuiClosed() {
        Keyboard.enableRepeatEvents(false);
    }

    @Override
    protected void actionPerformed(GuiButton button) {
        if (button instanceof Control control) control.action.run();
        if (mc.currentScreen == this) refresh();
    }

    @Override
    protected void mouseClicked(int x, int y, int button) {
        scroll.clear();
        for (var field : activeFields) field.input.mouseClicked(x, y, button);
        super.mouseClicked(x, y, button);
    }

    private void step(NumberBox field, int steps) {
        double value = field.value();
        if (!Double.isFinite(value)) value = field.initial;
        double next = field == divisions && value < 3 ? 16 : field.clamp.applyAsDouble(value + steps * field.step);
        field.input.setText(PortalReport.number(next));
        refresh();
    }

    @Override
    public void handleMouseInput() {
        super.handleMouseInput();
        int wheel = Mouse.getEventDWheel();
        if (wheel == 0 || mc.currentScreen != this) return;
        int x = Mouse.getEventX() * width / mc.displayWidth;
        int y = height - Mouse.getEventY() * height / mc.displayHeight - 1;
        for (int i = 0; i < activeFields.size(); i++) {
            var field = activeFields.get(i);
            if (!field.hit(x, y)) continue;
            int steps = scroll.steps(i, wheel);
            if (steps != 0) step(field, steps);
            return;
        }
        scroll.clear();
    }

    @Override
    protected void keyTyped(char character, int key) {
        scroll.clear();
        if (key == Keyboard.KEY_RETURN || key == Keyboard.KEY_NUMPADENTER) {
            save();
            return;
        }
        int index = -1;
        for (int i = 0; i < activeFields.size(); i++) {
            var field = activeFields.get(i);
            if (!field.input.isFocused()) continue;
            index = i;
            if (key == Keyboard.KEY_UP || key == Keyboard.KEY_DOWN) {
                step(field, key == Keyboard.KEY_UP ? 1 : -1);
                return;
            }
            if (key != Keyboard.KEY_TAB && field.input.textboxKeyTyped(character, key)) {
                refresh();
                return;
            }
        }
        if (key == Keyboard.KEY_TAB) {
            if (index >= 0) activeFields.get(index).input.setFocused(false);
            else if (isShiftKeyDown()) index = 0;
            var input = activeFields.get(Math.floorMod(index + (isShiftKeyDown() ? -1 : 1), activeFields.size())).input;
            input.setFocused(true);
            input.setCursorPositionEnd();
            input.setSelectionPos(0);
            return;
        }
        super.keyTyped(character, key);
    }

    private void label(NumberBox field, String key) {
        int x = field.input.xPosition;
        fontRendererObj.drawString(text(key), x, top + 112, floating ? TEXT_DARK : EditorStyle.TEXT_DISABLED);
        if (!floating) {
            String value = EditorStyle.fit(fontRendererObj, field.input.getText(), field.input.width);
            fontRendererObj.drawString(value, x, top + 130, EditorStyle.TEXT_DISABLED);
        }
    }

    @Override
    public void drawScreen(int x, int y, float ticks) {
        drawDefaultBackground();
        EditorStyle.window(left, top, WIDTH, HEIGHT);
        EditorStyle.emblem(left + 12, top + 8);
        fontRendererObj.drawString(text(kind.key() + ".name"), left + 31, top + 11, TEXT_DARK);
        EditorStyle.divider(left + 10, top + 24, WIDTH - 20);
        fontRendererObj.drawString(text("ui.snap"), left + 12, top + 37, TEXT_DARK);
        fontRendererObj.drawString("1/", left + 194, top + 37, TEXT_DARK);
        fontRendererObj.drawString(text("ui.width"), left + 12, top + 64, TEXT_DARK);
        fontRendererObj.drawString(text("ui.height"), left + 94, top + 64, TEXT_DARK);
        if (locked) {
            fontRendererObj.drawString(Integer.toString(settings.width()), left + 54, top + 64, TEXT_DARK);
            fontRendererObj.drawString(Integer.toString(settings.height()), left + 137, top + 64, TEXT_DARK);
        }
        if (reach != null) fontRendererObj.drawString(text("tool.range"), left + 177, top + 64, TEXT_DARK);
        fontRendererObj.drawString(text("ui.mode"), left + 12, top + 91, TEXT_DARK);
        label(distance, "tool.distance");
        label(yaw, "tool.yaw");
        label(pitch, "tool.pitch");
        label(roll, "tool.roll");
        String hint = text(locked ? "launcher.locked" : kind.key() + ".use");
        fontRendererObj.drawString(
            EditorStyle.fit(fontRendererObj, hint, WIDTH - 24),
            left + 12,
            top + 152,
            EditorStyle.TEXT_MUTED);
        EditorStyle.divider(left + 10, top + 166, WIDTH - 20);
        for (var field : activeFields) field.input.drawTextBox();
        super.drawScreen(x, y, ticks);
        for (var field : activeFields) {
            if (field.hit(x, y)) EditorStyle.tooltip(mc, width, height, x, y, field.tip);
        }
        for (var button : buttonList) {
            if (button instanceof Control control && control.tip != null && control.mousePressed(mc, x, y))
                EditorStyle.tooltip(mc, width, height, x, y, control.tip);
        }
        GL11.glColor4f(1, 1, 1, 1);
    }
}
