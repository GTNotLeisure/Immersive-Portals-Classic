package dev.immersiveportals.classic.editor;

import static dev.immersiveportals.classic.editor.EditorStyle.fit;
import static dev.immersiveportals.classic.editor.EditorStyle.text;

import java.util.Locale;
import java.util.UUID;

import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.renderer.RenderHelper;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;

import org.lwjgl.input.Keyboard;
import org.lwjgl.input.Mouse;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;

import cpw.mods.fml.relauncher.Side;
import cpw.mods.fml.relauncher.SideOnly;
import dev.immersiveportals.classic.client.ClientPortals;
import dev.immersiveportals.classic.client.DoorControls;
import dev.immersiveportals.classic.client.render.DoorPreview;
import dev.immersiveportals.classic.client.render.FormationEffects;
import dev.immersiveportals.classic.frameless.DoorEffect.Event;
import dev.immersiveportals.classic.frameless.DoorEffect.Phase;
import dev.immersiveportals.classic.frameless.DoorPanel;
import dev.immersiveportals.classic.frameless.DoorReply.Status;
import dev.immersiveportals.classic.frameless.DoorRequest;
import dev.immersiveportals.classic.frameless.DoorRequest.Action;
import dev.immersiveportals.classic.frameless.DoorTool;
import dev.immersiveportals.classic.frameless.DoorTool.Kind;
import dev.immersiveportals.classic.net.PortalNetwork;

@SideOnly(Side.CLIENT)
public class DoorScreen extends GuiScreen {

    private static final int ACCENT = EditorStyle.TOOL_ACCENT;
    private static final int TEXT = EditorStyle.TEXT_DARK;
    private static final int DIM = EditorStyle.TEXT_MUTED;
    private static final int DISABLED = EditorStyle.TEXT_DISABLED;
    private static final int ERROR = 0xffaa0000;
    private static final int WARN = 0xff884400;
    private static final int CONTENT = EditorStyle.TOOL_WIDTH - 2 * EditorStyle.TOOL_PAD;
    private static final int NEXT = 96;
    private static final int HEADER = EditorStyle.TOOL_HEADER + 4;
    private static final int PAIR = 3;
    private static final int BORDER = 4;
    private static final int PARTNER = 5;
    private static final int UNLINK = PARTNER + DoorPanel.MAX_PARTNERS;
    private static final int APPLY = UNLINK + 1;
    private static final int REMOVE = APPLY + 1;
    private static final int WORLD = REMOVE + 1;
    private static final int[] ORDER = { WORLD, PAIR, BORDER, PARTNER, PARTNER + 1, PARTNER + 2, PARTNER + 3, UNLINK, 0,
        1, 2, APPLY, REMOVE };
    private static final String[] FIELDS = { "ui.width", "ui.height", "door.range" };

    private final DoorPanel panel;
    private final DoorSelection draft;
    private final int slot;
    private final ItemStack[] icons = { new ItemStack(Blocks.grass), new ItemStack(Blocks.netherrack),
        new ItemStack(Blocks.end_stone), new ItemStack(Items.ender_eye) };
    private Layout layout;
    private int first = 1;
    private boolean draggingScroll;
    private int dragY;
    private int dragFirst;
    private int focus;
    private final ToolScroll scroll = new ToolScroll();
    private boolean keyboardFocus;
    private Action confirm;
    private double until;
    private Action sent;
    private double deadline;
    private String problem;
    private boolean finished;
    private boolean conflict;
    private boolean stale;

    private record Layout(int x, int top, int worlds, int rows, int row, int options, int candidates, int pitch,
        int fields, int line, int status, int bottom) {

        private static Layout arrange(int width, int height, DoorPanel panel, int partners, boolean compact) {
            int row = compact ? 12 : 18, pitch = compact ? 12 : 16, line = compact ? 16 : 19;
            int extra = panel.tuning() ? 0 : 26;
            int entries = panel.linked() ? 1 : partners;
            int status = compact ? 20 : 24;
            int fixed = HEADER + 4 + extra + entries * pitch + 5 + 3 * line + status + 28;
            int count = Math.min(
                5,
                panel.worlds()
                    .size());
            if (!compact && fixed + count * row > height - 8) return arrange(width, height, panel, partners, true);
            int rows = Math.min(count, Math.max(2, (height - 8 - fixed) / row));
            int x = Math.max(4, width - EditorStyle.TOOL_WIDTH - 8) + EditorStyle.TOOL_PAD;
            int top = Math.max(4, (height - fixed - rows * row) / 2);
            int options = top + HEADER + rows * row + 4;
            int candidates = options + extra;
            int fields = candidates + entries * pitch + 5;
            int info = fields + 3 * line;
            return new Layout(
                x,
                top,
                top + HEADER,
                rows,
                row,
                options,
                candidates,
                pitch,
                fields,
                line,
                info,
                info + status);
        }

        private int field(int mouseY) {
            if (mouseY < fields || mouseY >= status || (mouseY - fields) % line >= fieldHeight()) return -1;
            return (mouseY - fields) / line;
        }

        private int fieldHeight() {
            return line < 19 ? 14 : 16;
        }

        private int trackTop() {
            return worlds + row;
        }

        private int trackLength() {
            return (rows - 1) * row;
        }

        private int thumbHeight(int count) {
            return Math.max(10, trackLength() * (rows - 1) / (count - 1));
        }

        private int thumbTop(int count, int first) {
            return trackTop() + (trackLength() - thumbHeight(count)) * (first - 1) / (count - rows);
        }
    }

    public DoorScreen(DoorPanel panel, int slot) {
        this.panel = panel;
        this.slot = slot;
        draft = new DoorSelection(panel);
    }

    public boolean session(long token) {
        return panel.token() == token;
    }

    @Override
    public boolean doesGuiPauseGame() {
        return false;
    }

    @Override
    public void initGui() {
        scroll.clear();
        draggingScroll = false;
        confirm = null;
        arrange();
    }

    private void arrange() {
        draggingScroll = false;
        layout = Layout.arrange(
            width,
            height,
            panel,
            draft.partners()
                .size(),
            false);
        if (draft.index() > 0)
            first = Math.max(1, Math.min(draft.index(), Math.max(first, draft.index() - layout.rows + 2)));
        else first = 1;
        first = Math.max(
            1,
            Math.min(
                first,
                panel.worlds()
                    .size() - layout.rows
                    + 1));
    }

    private void edited() {
        confirm = null;
        problem = null;
        conflict = false;
        arrange();
    }

    public DoorPreview.Target preview() {
        if (mc.thePlayer == null || mc.thePlayer.dimension != panel.site()
            .dimension() || sent != null) return null;
        var partner = draft.partner();
        return DoorControls.inspect(
            mc,
            panel.site(),
            draft.settings(),
            draft.centered(),
            panel.id(),
            partner == null ? null : partner.id(),
            conflict || draft.overlap());
    }

    private String blocked(DoorPreview.Target target) {
        if (stale) return text(Status.CHANGED.key());
        if (!draft.canChoose(draft.index())) return text(Status.WORLD.key());
        if (target == null) return text(Status.UNLOADED.key());
        return target.blocked() || !target.space()
            .clear() ? target.status() : null;
    }

    private void submit(Action action) {
        if (sent != null || stale) return;
        if (action == Action.UNLINK && !panel.linked() || action == Action.REMOVE && !panel.tuning()) return;
        double now = FormationEffects.time();
        if (action == Action.APPLY) {
            if (!draft.changed() || blocked(preview()) != null) return;
            if (!panel.tuning()) FormationEffects.request(
                new Event(Phase.WAIT, UUID.randomUUID(), panel.site(), draft.settings(), draft.centered(), null));
        } else if (confirm != action || now > until) {
            confirm = action;
            until = now + 3;
            problem = null;
            return;
        }
        confirm = null;
        sent = action;
        deadline = now + 20;
        var partner = draft.partner();
        PortalNetwork.sendToServer(
            new DoorRequest(
                action,
                slot,
                panel.token(),
                draft.destination(),
                draft.preferences(),
                partner == null ? null : partner.id()));
    }

    public boolean result(long token, Status result) {
        if (panel.token() != token || sent == null) return false;
        boolean success = switch (result) {
            case PAIRED, WAITING, UNLINKED, REMOVED, OK -> true;
            default -> false;
        };
        if (sent == Action.APPLY && !panel.tuning()) FormationEffects.complete(success);
        sent = null;
        if (success) {
            finished = true;
            mc.displayGuiScreen(null);
        } else {
            problem = text(result.key());
            stale = result == Status.CHANGED;
            conflict = result == Status.OVERLAP && draft.partner() != null;
        }
        return true;
    }

    @Override
    public void updateScreen() {
        var tool = DoorTool.held(mc.thePlayer);
        if (tool == null || tool.kind() != (panel.tuning() ? Kind.TUNER : Kind.ANCHOR)
            || mc.thePlayer.dimension != panel.site()
                .dimension()
            || mc.thePlayer.inventory.currentItem != slot) {
            mc.displayGuiScreen(null);
            return;
        }
        if (FormationEffects.time() > until) confirm = null;
        if (sent != null && FormationEffects.time() > deadline) {
            FormationEffects.complete(false);
            sent = null;
            stale = true;
            problem = text("door.timeout");
            cancel();
        }
    }

    private void cancel() {
        if (finished || mc.thePlayer == null || mc.getNetHandler() == null) return;
        finished = true;
        PortalNetwork.sendToServer(new DoorRequest(Action.CANCEL, slot, panel.token(), 0, panel.settings(), null));
    }

    @Override
    public void onGuiClosed() {
        if (sent != null && !panel.tuning()) FormationEffects.complete(true);
        cancel();
    }

    private void adjust(int field, int steps) {
        confirm = null;
        if (field >= 0 && field <= BORDER) focus = field;
        if (draft.adjust(field, steps)) edited();
    }

    private void cycle(int step) {
        confirm = null;
        if (draft.cycle(step)) {
            edited();
            if (focus >= PAIR && focus < UNLINK || !available(focus)) focus = WORLD;
        }
    }

    private boolean available(int control) {
        return switch (control) {
            case WORLD -> {
                boolean other = false;
                for (int i = 0; i < panel.worlds()
                    .size(); i++) {
                    if (i != draft.index() && draft.canChoose(i)) {
                        other = true;
                        break;
                    }
                }
                yield other;
            }
            case PAIR, BORDER -> panel.localOptions(draft.destination());
            case UNLINK -> panel.linked();
            case APPLY -> draft.changed() && blocked(preview()) == null;
            case REMOVE -> panel.tuning();
            default -> control >= 0 && (control < PAIR || control >= PARTNER && control - PARTNER < draft.partners()
                .size());
        };
    }

    private void nextFocus(int direction) {
        confirm = null;
        int index = 0;
        for (int i = 0; i < ORDER.length; i++) if (ORDER[i] == focus) index = i;
        for (int i = 0; i < ORDER.length; i++) {
            index = Math.floorMod(index + direction, ORDER.length);
            if (available(ORDER[index])) {
                focus = ORDER[index];
                break;
            }
        }
    }

    private void activate() {
        if (!available(focus)) return;
        switch (focus) {
            case PAIR, BORDER -> adjust(focus, 1);
            case WORLD -> cycle(isShiftKeyDown() ? -1 : 1);
            case UNLINK -> submit(Action.UNLINK);
            case REMOVE -> submit(Action.REMOVE);
            case 0, 1, 2, APPLY -> submit(Action.APPLY);
            default -> {
                draft.choose(focus - PARTNER);
                edited();
            }
        }
    }

    private void stepFocused(int direction) {
        if (focus == WORLD) cycle(direction);
        else if (focus < PAIR) adjust(focus, direction);
        else if (focus == PAIR || focus == BORDER) {
            boolean value = focus == PAIR ? draft.settings()
                .pair()
                : draft.settings()
                    .border();
            if (value != (direction > 0)) adjust(focus, direction);
        } else nextFocus(direction);
    }

    @Override
    protected void keyTyped(char letter, int key) {
        if (key == Keyboard.KEY_ESCAPE) {
            mc.displayGuiScreen(null);
            return;
        }
        if (sent != null || stale) return;
        boolean usingKeyboard = keyboardFocus;
        keyboardFocus = true;
        scroll.clear();
        switch (key) {
            case Keyboard.KEY_TAB -> nextFocus(isShiftKeyDown() ? -1 : 1);
            case Keyboard.KEY_UP, Keyboard.KEY_PRIOR -> cycle(-1);
            case Keyboard.KEY_DOWN, Keyboard.KEY_NEXT -> cycle(1);
            case Keyboard.KEY_LEFT, Keyboard.KEY_MINUS, Keyboard.KEY_SUBTRACT -> stepFocused(-1);
            case Keyboard.KEY_RIGHT, Keyboard.KEY_EQUALS, Keyboard.KEY_ADD -> stepFocused(1);
            case Keyboard.KEY_RETURN, Keyboard.KEY_NUMPADENTER, Keyboard.KEY_SPACE -> {
                if (!Keyboard.isRepeatEvent()) {
                    if (!usingKeyboard && (focus == WORLD || focus >= PAIR && focus < UNLINK)
                        && key != Keyboard.KEY_SPACE) {
                        focus = APPLY;
                    }
                    activate();
                }
            }
            default -> super.keyTyped(letter, key);
        }
    }

    @Override
    public void handleMouseInput() {
        super.handleMouseInput();
        int raw = Mouse.getEventDWheel();
        if (sent != null || stale || raw == 0) return;
        int x = Mouse.getEventX() * width / mc.displayWidth - layout.x;
        int y = height - Mouse.getEventY() * height / mc.displayHeight - 1;
        keyboardFocus = false;
        confirm = null;
        int field = layout.field(y);
        if (x < 0 || x >= CONTENT || field < 0 && (y < layout.worlds || y >= layout.options - 4)) {
            scroll.clear();
            return;
        }
        int steps = scroll.steps(field, raw);
        if (steps == 0) return;
        if (field >= 0) adjust(field, steps);
        else {
            draggingScroll = false;
            int last = Math.max(
                1,
                panel.worlds()
                    .size() - layout.rows
                    + 1);
            first = Math.min(last, Math.max(1, first - steps));
        }
    }

    private int world(int row) {
        return row == 0 ? 0 : first + row - 1;
    }

    @Override
    protected void mouseClicked(int mouseX, int y, int button) {
        int x = mouseX - layout.x;
        keyboardFocus = false;
        scroll.clear();
        boolean unlink = panel.linked() && y >= layout.candidates && y < layout.fields - 5;
        boolean remove = panel.tuning() && x >= NEXT && y >= layout.bottom && y < layout.bottom + 20;
        if (button != 0 || x < 0 || x >= CONTENT || !unlink && !remove) confirm = null;
        if (button != 0 || x < 0 || x >= CONTENT) return;
        if (y >= layout.top + 3 && y < layout.top + 15 && x >= CONTENT - 16) {
            mc.displayGuiScreen(null);
            return;
        }
        if (sent != null || stale || y < layout.worlds) return;
        if (y < layout.options - 4) {
            int count = panel.worlds()
                .size();
            if (count > layout.rows && layout.rows > 1 && x >= CONTENT - 6 && y >= layout.trackTop()) {
                int top = layout.thumbTop(count, first);
                int thumb = layout.thumbHeight(count);
                draggingScroll = true;
                dragY = y;
                if (y < top || y >= top + thumb) {
                    int travel = layout.trackLength() - thumb;
                    int offset = Math.max(0, Math.min(travel, y - layout.trackTop() - thumb / 2));
                    first = 1 + Math.round((float) offset * (count - layout.rows) / travel);
                }
                dragFirst = first;
                return;
            }
            int index = world((y - layout.worlds) / layout.row);
            if (!draft.canChoose(index)) return;
            focus = WORLD;
            if (draft.select(index)) edited();
        } else if (y >= layout.options && y < layout.candidates) {
            if (panel.localOptions(draft.destination())) adjust(PAIR + (y - layout.options) / 13, 1);
        } else if (y >= layout.candidates && y < layout.fields - 5) {
            if (panel.linked()) {
                focus = UNLINK;
                submit(Action.UNLINK);
            } else {
                focus = PARTNER + (y - layout.candidates) / layout.pitch;
                draft.choose(focus - PARTNER);
                edited();
            }
        } else if (layout.field(y) >= 0) {
            focus = layout.field(y);
            if (x >= CONTENT - 44 && x < CONTENT - 33) adjust(focus, -1);
            else if (x >= CONTENT - 11) adjust(focus, 1);
        } else if (y >= layout.bottom && y < layout.bottom + 20) {
            if (!panel.tuning() || x < NEXT - 4) {
                focus = APPLY;
                submit(Action.APPLY);
            } else if (x >= NEXT) {
                focus = REMOVE;
                submit(Action.REMOVE);
            }
        }
    }

    private void label(String string, int x, int y, int width, int color) {
        fontRendererObj.drawString(fit(fontRendererObj, string, width), x, y, color);
    }

    private boolean hover(int x, int y, int start, int h) {
        return sent == null && !stale && x >= layout.x && x < layout.x + CONTENT && y >= start && y < start + h;
    }

    @Override
    protected void mouseClickMove(int mouseX, int mouseY, int button, long elapsed) {
        if (draggingScroll && button == 0) {
            updateScrollFromMouse(mouseY);
            return;
        }
        super.mouseClickMove(mouseX, mouseY, button, elapsed);
    }

    @Override
    protected void mouseMovedOrUp(int mouseX, int mouseY, int state) {
        if (state == 0) draggingScroll = false;
        super.mouseMovedOrUp(mouseX, mouseY, state);
    }

    private void updateScrollFromMouse(int mouseY) {
        int count = panel.worlds()
            .size();
        if (count <= layout.rows || layout.rows <= 1) return;
        int travel = layout.trackLength() - layout.thumbHeight(count);
        int delta = Math.round((float) (mouseY - dragY) * (count - layout.rows) / travel);
        first = Math.max(1, Math.min(count - layout.rows + 1, dragFirst + delta));
    }

    private void background(int mx, int my) {
        int x = layout.x, y = layout.top;
        EditorStyle.toolPanel(
            fontRendererObj,
            x - EditorStyle.TOOL_PAD,
            y,
            layout.bottom + 28 - y,
            text(panel.tuning() ? "door.tune" : "door.place"),
            20,
            false);
        boolean over = mx >= x + CONTENT - 16 && mx < x + CONTENT && my >= y + 3 && my < y + 15;
        EditorStyle.toolButton(
            fontRendererObj,
            x + CONTENT - 16,
            y + 3,
            16,
            12,
            "×",
            true,
            over,
            false,
            true,
            EditorStyle.RED);
    }

    private void row(int y, int height, int width, boolean selected, boolean hot) {
        if (!selected && !hot) return;
        int x = layout.x;
        EditorStyle.slot(x, y, width, height, selected ? 0xffaacbc1 : 0xffb5c3da);
    }

    private String dimension(int id) {
        return switch (id) {
            case 0 -> text("door.overworld");
            case -1 -> text("door.nether");
            case 1 -> text("door.end");
            default -> {
                String name = ClientPortals.terrain()
                    .dimensionName(id);
                yield name.isEmpty() ? text("ui.dimension", id) : name + "  " + id;
            }
        };
    }

    private void icon(int dimension, int x, int y, int size) {
        int icon = switch (dimension) {
            case 0 -> 0;
            case -1 -> 1;
            case 1 -> 2;
            default -> 3;
        };
        GL11.glPushMatrix();
        GL11.glPushAttrib(
            GL11.GL_ENABLE_BIT | GL11.GL_LIGHTING_BIT | GL11.GL_COLOR_BUFFER_BIT | GL11.GL_DEPTH_BUFFER_BIT);
        try {
            GL11.glTranslatef(x, y, 0);
            float scale = size / 16F;
            GL11.glScalef(scale, scale, 1);
            GL11.glColor4f(1, 1, 1, 1);
            GL11.glEnable(GL11.GL_DEPTH_TEST);
            GL11.glEnable(GL12.GL_RESCALE_NORMAL);
            RenderHelper.enableGUIStandardItemLighting();
            itemRender.renderItemAndEffectIntoGUI(fontRendererObj, mc.getTextureManager(), icons[icon], 0, 0);
        } finally {
            RenderHelper.disableStandardItemLighting();
            GL11.glPopAttrib();
            GL11.glPopMatrix();
        }
    }

    private void destinations(int mx, int my) {
        int x = layout.x, h = layout.row;
        int size = h < 16 ? 12 : 16;
        int count = panel.worlds()
            .size();
        GL11.glPushAttrib(
            GL11.GL_ENABLE_BIT | GL11.GL_CURRENT_BIT
                | GL11.GL_LIGHTING_BIT
                | GL11.GL_COLOR_BUFFER_BIT
                | GL11.GL_DEPTH_BUFFER_BIT);
        try {
            for (int i = 0; i < layout.rows; i++) {
                int index = world(i);
                if (index >= count) break;
                int id = panel.worlds()
                    .get(index)
                    .dimension();
                int y = layout.worlds + i * h, labelY = y + (h - 8) / 2;
                boolean selected = index == draft.index(), allowed = draft.canChoose(index);
                boolean track = i > 0 && count > layout.rows;
                row(
                    y,
                    h,
                    CONTENT - (track ? 8 : 0),
                    selected,
                    allowed && hover(mx, my, y, h) && (!track || mx < x + CONTENT - 6));
                icon(id, x + 5, y + (h - size) / 2, size);
                String badge = !allowed ? text(panel.linked() ? "door.locked" : "door.offline")
                    : index == 0 ? text("door.here") : "";
                int n = fontRendererObj.getStringWidth(badge);
                label(
                    dimension(id),
                    x + size + 8,
                    labelY,
                    CONTENT - size - 16 - n - (track ? 6 : 0),
                    !allowed ? DISABLED : selected ? ACCENT : TEXT);
                EditorStyle
                    .right(fontRendererObj, badge, x + CONTENT - (track ? 11 : 5), labelY, allowed ? DIM : DISABLED);
            }
        } finally {
            GL11.glPopAttrib();
        }
        if (count > layout.rows && layout.rows > 1) {
            int p = x + CONTENT - 6, y = layout.trackTop(), length = layout.trackLength();
            int thumb = layout.thumbHeight(count);
            int start = layout.thumbTop(count, first);
            EditorStyle.well(p, y, 6, length);
            EditorStyle.button(
                p,
                start,
                6,
                thumb,
                true,
                draggingScroll || mx >= p && hover(mx, my, start, thumb),
                false,
                EditorStyle.AQUA);
        }
    }

    private void toggle(int y, String key, boolean value, int mx, int my) {
        boolean enabled = panel.localOptions(draft.destination()) && sent == null && !stale;
        EditorStyle.toolButton(
            fontRendererObj,
            layout.x,
            y,
            CONTENT,
            12,
            text(key),
            enabled,
            hover(mx, my, y, 13),
            value,
            false,
            EditorStyle.MINT);
    }

    private void options(int mx, int my) {
        var settings = draft.settings();
        if (!panel.tuning()) {
            toggle(layout.options, "door.pair", settings.pair(), mx, my);
            toggle(layout.options + 13, "door.border", settings.border(), mx, my);
        }
        int x = layout.x, h = layout.pitch;
        if (panel.linked()) {
            int y = layout.candidates;
            EditorStyle.toolButton(
                fontRendererObj,
                x,
                y,
                CONTENT,
                h,
                text(confirm == Action.UNLINK ? "door.confirmUnlink" : "door.unlink"),
                sent == null && !stale,
                hover(mx, my, y, h),
                confirm == Action.UNLINK,
                true,
                EditorStyle.RED);
            return;
        }
        for (int i = 0; i < draft.partners()
            .size(); i++) {
            var p = draft.partners()
                .get(i);
            boolean selected = p == draft.partner();
            int y = layout.candidates + h * i, labelY = y + (h - 8) / 2;
            row(y, h, CONTENT, selected, hover(mx, my, y, h));
            String distance = draft.local() ? text(
                "door.distance",
                Math.round(
                    Math.sqrt(
                        panel.site()
                            .base()
                            .distanceSquaredTo(
                                p.site()
                                    .base()))))
                : text(
                    "ui.dimension",
                    p.site()
                        .dimension());
            boolean invalid = selected && (conflict || draft.overlap());
            if (invalid) distance = text("door.conflict");
            int color = invalid ? ERROR : selected ? ACCENT : TEXT;
            label(
                "#" + p.id()
                    .toString()
                    .substring(0, 6)
                    + "  "
                    + p.settings()
                        .width()
                    + "×"
                    + p.settings()
                        .height(),
                x + 5,
                labelY,
                CONTENT - 60,
                color);
            EditorStyle.right(fontRendererObj, fit(fontRendererObj, distance, 48), x + CONTENT - 4, labelY, color);
        }
    }

    private void partnerTip(int mx, int my) {
        int count = draft.partners()
            .size();
        if (count == 0 || sent != null || stale) return;
        int row = focus - PARTNER;
        if (hover(mx, my, layout.candidates, count * layout.pitch)) {
            row = (my - layout.candidates) / layout.pitch;
        } else if (keyboardFocus && row >= 0 && row < count) {
            mx = layout.x;
            my = layout.candidates + row * layout.pitch;
        } else return;
        var site = draft.partners()
            .get(row)
            .site();
        if (site.floating()) {
            var center = site.base();
            var tip = String.format(
                Locale.ROOT,
                "%s · DIM %d · %.2f, %.2f, %.2f",
                text("tool.floating"),
                site.dimension(),
                center.x(),
                center.y(),
                center.z());
            EditorStyle.tooltip(mc, width, height, mx, my, tip);
            return;
        }
        String face = text(
            "probe." + site.face()
                .name()
                .toLowerCase(Locale.ROOT));
        String top = text(
            "probe." + site.up()
                .name()
                .toLowerCase(Locale.ROOT));
        var tip = text("door.partnerSite", site.dimension(), site.x(), site.y(), site.z(), face, top);
        EditorStyle.tooltip(mc, width, height, mx, my, tip);
    }

    private void fields(int mx, int my) {
        var size = draft.settings();
        int a = layout.x + CONTENT - 44;
        for (int i = 0; i < 3; i++) {
            int y = layout.fields + i * layout.line, h = layout.fieldHeight(), ly = y + (h - 8) / 2;
            boolean hot = hover(mx, my, y, h);
            int color = hot || keyboardFocus && i == focus ? ACCENT : TEXT;
            int value = switch (i) {
                case 0 -> size.width();
                case 1 -> size.height();
                default -> size.range();
            };
            label(text(FIELDS[i]), layout.x + 3, ly, CONTENT - 50, color);
            boolean unlocked = sent == null && !stale;
            EditorStyle.readout(fontRendererObj, a + 12, y, 20, h, Integer.toString(value));
            arrow(a, y, h, "<", unlocked && !size.equals(size.step(i, -1)), hot && mx >= a && mx < a + 11);
            arrow(a + 33, y, h, ">", unlocked && !size.equals(size.step(i, 1)), hot && mx >= a + 33);
        }
    }

    private void arrow(int x, int y, int h, String glyph, boolean enabled, boolean hot) {
        EditorStyle.toolButton(fontRendererObj, x, y, 11, h, glyph, enabled, hot, false, false, EditorStyle.AQUA);
    }

    private void action(int x, int w, String key, boolean danger, boolean enabled, int mx, int my) {
        int y = layout.bottom;
        boolean hot = mx >= x && mx < x + w && hover(mx, my, y, 20);
        EditorStyle.toolButton(
            fontRendererObj,
            x,
            y,
            w,
            20,
            text(key),
            enabled,
            hot,
            !danger,
            danger,
            danger ? EditorStyle.RED : EditorStyle.MINT);
    }

    private void statusMessage(String line, int x, int center, int color) {
        if (fontRendererObj.getStringWidth(line) <= CONTENT) {
            label(line, x, center, CONTENT, color);
            return;
        }
        var rows = fontRendererObj.listFormattedStringToWidth(line, CONTENT);
        if (!rows.isEmpty()) label(rows.get(0), x, center - 5, CONTENT, color);
        if (rows.size() > 1) label(rows.get(1), x, center + 5, CONTENT, color);
    }

    private void status(int mx, int my) {
        int x = layout.x, y = layout.status + (layout.bottom - layout.status - 8) / 2;
        String invalid = sent == null ? blocked(preview()) : null;
        boolean canSubmit = invalid == null && sent == null && draft.changed();
        if (sent != null) {
            int lit = (int) (FormationEffects.time() / .09) & 3;
            for (int i = 0; i < 4; i++) {
                int px = x + (i == 1 || i == 2 ? 3 : 0), py = y + (i >= 2 ? 4 : 1);
                drawRect(px, py, px + 2, py + 2, i == lit ? ACCENT : DISABLED);
            }
            label(text("door.working"), x + 11, y, CONTENT - 11, DIM);
        } else if (confirm != null) statusMessage(text("door.confirm"), x, y, WARN);
        else if (problem != null || invalid != null) statusMessage(problem != null ? problem : invalid, x, y, ERROR);
        else {
            var site = panel.site();
            String hint = draft.partner() != null ? text("door.linkHint")
                : !draft.changed() ? text("door.unchanged") : text("door.position", site.x(), site.y(), site.z());
            statusMessage(hint, x, y, DIM);
        }
        action(
            x,
            panel.tuning() ? NEXT - 4 : CONTENT,
            panel.tuning() ? "door.apply" : "door.create",
            false,
            canSubmit,
            mx,
            my);
        if (panel.tuning()) action(
            x + NEXT,
            CONTENT - NEXT,
            confirm == Action.REMOVE ? "door.confirmRemove" : "door.remove",
            true,
            sent == null && !stale,
            mx,
            my);
    }

    private void drawFocus() {
        if (!keyboardFocus || sent != null || stale) return;
        int x = layout.x;
        switch (focus) {
            case 0, 1, 2 -> EditorStyle
                .focus(x + CONTENT - 44, layout.fields + focus * layout.line, 44, layout.fieldHeight());
            case WORLD -> EditorStyle.focus(x, layout.worlds, CONTENT, layout.rows * layout.row);
            case PAIR, BORDER -> EditorStyle.focus(x, layout.options + (focus - PAIR) * 13, CONTENT, 12);
            case UNLINK -> EditorStyle.focus(x, layout.candidates, CONTENT, layout.pitch);
            case APPLY -> EditorStyle.focus(x, layout.bottom, panel.tuning() ? NEXT - 4 : CONTENT, 20);
            case REMOVE -> EditorStyle.focus(x + NEXT, layout.bottom, CONTENT - NEXT, 20);
            default -> EditorStyle
                .focus(x, layout.candidates + (focus - PARTNER) * layout.pitch, CONTENT, layout.pitch);
        }
    }

    @Override
    public void drawScreen(int mouseX, int mouseY, float partialTicks) {
        background(mouseX, mouseY);
        destinations(mouseX, mouseY);
        options(mouseX, mouseY);
        fields(mouseX, mouseY);
        status(mouseX, mouseY);
        drawFocus();
        partnerTip(mouseX, mouseY);
        GL11.glColor4f(1, 1, 1, 1);
    }
}
