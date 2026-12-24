package dev.immersiveportals.classic.editor;

import java.util.List;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.FontRenderer;
import net.minecraft.client.gui.Gui;
import net.minecraft.client.gui.GuiButton;
import net.minecraft.client.settings.GameSettings;
import net.minecraft.util.StatCollector;

import org.lwjgl.input.Keyboard;

import cpw.mods.fml.relauncher.Side;
import cpw.mods.fml.relauncher.SideOnly;

@SideOnly(Side.CLIENT)
public class EditorStyle extends Gui {

    // Vanilla Minecraft UI palette & semantic accents
    public static final int MINT = 0xff55ff55;
    public static final int GOLD = 0xffffaa00;
    public static final int ICE = 0xffffffff;
    public static final int MUTED = 0xffaaaaaa;
    public static final int RED = 0xffff5555;
    public static final int AQUA = 0xff55ffff;
    public static final int TEXT_DARK = 0xff404040;
    public static final int TEXT_MUTED = 0xff666666;
    public static final int TEXT_DISABLED = 0xff7f7f7f;
    protected static final int TOOL_WIDTH = 178;
    protected static final int TOOL_PAD = 6;
    protected static final int TOOL_HEADER = 16;
    protected static final int TOOL_ACCENT = 0xff1a4a7a;

    // Classic Minecraft container stone-gray bevel colors (matching demo_background / inventory)
    public static final int PANEL_BG = 0xffc6c6c6;
    public static final int PANEL_LIGHT = 0xffffffff;
    public static final int PANEL_SHADOW = 0xff555555;
    public static final int PANEL_OUTLINE = 0xff000000;

    // Recessed slot / inset well colors (matching vanilla item slots & list wells)
    public static final int INSET = 0xff1e1e1e;
    public static final int SLOT_BG = 0xff8b8b8b;
    public static final int SLOT_DARK = 0xff373737;
    public static final int SLOT_LIGHT = 0xffffffff;
    public static final int EDGE = 0xff8b8b8b;

    // Vanilla tooltip / HUD overlay colors (matching GuiScreen.drawHoveringText)
    public static final int HUD_BG = 0xd8100010;
    public static final int HUD_BORDER_TOP = 0xc85000ff;
    public static final int HUD_BORDER_BOT = 0xc828007f;

    // Classic vanilla button bevel colors (drawn procedurally without fixed-size textures)
    public static final int BTN_IDLE = 0xff7c7c7c;
    public static final int BTN_HOVER = 0xff7c87a8;
    public static final int BTN_ACTIVE = 0xff587c6c;
    public static final int BTN_DISABLED = 0xff4a4a4a;
    public static final int BTN_LIGHT = 0xffb8b8b8;
    public static final int BTN_LIGHT_HOVER = 0xffb8c4e4;
    public static final int BTN_DARK = 0xff464646;

    private EditorStyle() {}

    protected static void toolPanel(FontRenderer font, int x, int y, int height, String title, int reserve,
        boolean draggable) {
        window(x, y, TOOL_WIDTH, height);
        divider(x + 4, y + TOOL_HEADER, TOOL_WIDTH - 8);
        String header = draggable ? ":: " + title : title;
        font.drawString(
            fit(font, header, TOOL_WIDTH - 2 * TOOL_PAD - reserve),
            x + TOOL_PAD,
            y + 5,
            draggable ? TOOL_ACCENT : TEXT_DARK);
    }

    protected static String readout(FontRenderer font, int x, int y, int width, int height, String value) {
        well(x, y, width, height);
        String line = fit(font, value, width - 2);
        font.drawStringWithShadow(line, x + (width - font.getStringWidth(line)) / 2, y + (height - 8) / 2, ICE);
        return line;
    }

    protected static void toolButton(FontRenderer font, int x, int y, int w, int h, String label, boolean enabled,
        boolean hover, boolean active, boolean danger, int accent) {
        button(x, y, w, h, enabled, hover, active, accent);
        String line = fit(font, label, w - 2);
        int ink = !enabled ? MUTED
            : danger ? (hover ? 0xffffaaaa : 0xffff7777) : hover ? 0xffffffa0 : active ? ICE : 0xffe0e0e0;
        font.drawStringWithShadow(line, x + (w - font.getStringWidth(line)) / 2, y + (h - 8) / 2, ink);
    }

    public static String text(String key, Object... args) {
        String full = "ipclassic." + key;
        if (args.length != 0) return StatCollector.translateToLocalFormatted(full, args);
        String label = StatCollector.translateToLocal(full);
        if (label.indexOf('{') < 0) return label;
        var settings = Minecraft.getMinecraft().gameSettings;
        label = bind(label, "{use}", settings.keyBindUseItem.getKeyCode());
        label = bind(label, "{attack}", settings.keyBindAttack.getKeyCode());
        label = bind(label, "{pick}", settings.keyBindPickBlock.getKeyCode());
        return bind(label, "{sneak}", settings.keyBindSneak.getKeyCode());
    }

    private static String bind(String label, String token, int code) {
        if (!label.contains(token)) return label;
        String key = switch (code) {
            case -100 -> StatCollector.translateToLocal("ipclassic.key.left");
            case -99 -> StatCollector.translateToLocal("ipclassic.key.right");
            case -98 -> StatCollector.translateToLocal("ipclassic.key.middle");
            case Keyboard.KEY_LSHIFT -> "Shift";
            case Keyboard.KEY_NONE -> StatCollector.translateToLocal("ipclassic.key.unbound");
            default -> GameSettings.getKeyDisplayString(code);
        };
        return label.replace(token, key);
    }

    /**
     * Draws a Minecraft-style beveled stone-gray container window (procedural, scalable to any size).
     */
    public static void window(int x, int y, int w, int h) {
        // Outer 1px black frame with clipped 1px corners
        drawRect(x + 1, y, x + w - 1, y + 1, PANEL_OUTLINE);
        drawRect(x + 1, y + h - 1, x + w - 1, y + h, PANEL_OUTLINE);
        drawRect(x, y + 1, x + 1, y + h - 1, PANEL_OUTLINE);
        drawRect(x + w - 1, y + 1, x + w, y + h - 1, PANEL_OUTLINE);

        // Main stone-gray fill
        drawRect(x + 1, y + 1, x + w - 1, y + h - 1, PANEL_BG);

        // 2px top-left bright bevel
        drawRect(x + 1, y + 1, x + w - 2, y + 3, PANEL_LIGHT);
        drawRect(x + 1, y + 1, x + 3, y + h - 2, PANEL_LIGHT);

        // 2px bottom-right shadow bevel
        drawRect(x + 2, y + h - 3, x + w - 1, y + h - 1, PANEL_SHADOW);
        drawRect(x + w - 3, y + 2, x + w - 1, y + h - 1, PANEL_SHADOW);

        // Corner bevel blend pixels
        drawRect(x + w - 3, y + 1, x + w - 1, y + 3, PANEL_BG);
        drawRect(x + 1, y + h - 3, x + 3, y + h - 1, PANEL_BG);
    }

    /**
     * Draws a dark translucent Minecraft tooltip-style card for in-world HUD overlays.
     */
    public static void panel(int x, int y, int w, int h, int accent) {
        // Outer dark background with 1px notched corners (vanilla tooltip silhouette)
        drawRect(x + 1, y, x + w - 1, y + h, HUD_BG);
        drawRect(x, y + 1, x + w, y + h - 1, HUD_BG);

        // Inner 1px border (vanilla purple-tinted or semantic accent)
        int topBorder = (accent & 0x00ffffff) | 0xb0000000;
        int botBorder = darken(accent, 0.55f) | 0xb0000000;
        drawRect(x + 1, y + 1, x + w - 1, y + 2, topBorder);
        drawRect(x + 1, y + h - 2, x + w - 1, y + h - 1, botBorder);
        drawRect(x + 1, y + 2, x + 2, y + h - 2, topBorder);
        drawRect(x + w - 2, y + 2, x + w - 1, y + h - 2, botBorder);
    }

    /**
     * Draws a recessed vanilla-style slot/inset box (dark top-left border, light bottom-right border).
     */
    public static void slot(int x, int y, int w, int h, int fill) {
        drawRect(x, y, x + w, y + h, fill);
        drawRect(x, y, x + w - 1, y + 1, SLOT_DARK);
        drawRect(x, y, x + 1, y + h - 1, SLOT_DARK);
        drawRect(x + 1, y + h - 1, x + w, y + h, SLOT_LIGHT);
        drawRect(x + w - 1, y + 1, x + w, y + h, SLOT_LIGHT);
    }

    /**
     * Draws a dark recessed well (for canvas, list containers, or numeric readouts).
     */
    public static void well(int x, int y, int w, int h) {
        slot(x, y, w, h, INSET);
    }

    /**
     * Draws a procedural vanilla-style Minecraft button with 1px black outline and 3D bevels.
     */
    public static void button(int x, int y, int w, int h, boolean enabled, boolean hovered, boolean active,
        int accent) {
        drawRect(x, y, x + w, y + h, PANEL_OUTLINE);
        if (!enabled) {
            drawRect(x + 1, y + 1, x + w - 1, y + h - 1, BTN_DISABLED);
            return;
        }
        int fill = hovered ? BTN_HOVER : active ? BTN_ACTIVE : BTN_IDLE;
        int hi = hovered ? BTN_LIGHT_HOVER : BTN_LIGHT;
        int lo = BTN_DARK;
        drawRect(x + 1, y + 1, x + w - 1, y + h - 1, fill);
        drawRect(x + 1, y + 1, x + w - 2, y + 2, hi);
        drawRect(x + 1, y + 1, x + 2, y + h - 2, hi);
        drawRect(x + 2, y + h - 2, x + w - 1, y + h - 1, lo);
        drawRect(x + w - 2, y + 2, x + w - 1, y + h - 1, lo);
        if (active) {
            drawRect(x + 1, y + h - 3, x + w - 1, y + h - 2, accent);
        }
    }

    /**
     * Draws a horizontal etched divider line on a stone-gray container background.
     */
    public static void divider(int x, int y, int w) {
        drawRect(x, y, x + w, y + 1, PANEL_SHADOW);
        drawRect(x, y + 1, x + w, y + 2, PANEL_LIGHT);
    }

    public static void emblem(int x, int y) {
        ring(x, y + 2, GOLD);
        ring(x + 5, y, AQUA);
    }

    private static void ring(int x, int y, int color) {
        drawRect(x + 1, y, x + 7, y + 1, color);
        drawRect(x + 1, y + 10, x + 7, y + 11, color);
        drawRect(x, y + 1, x + 1, y + 10, color);
        drawRect(x + 7, y + 1, x + 8, y + 10, color);
    }

    public static String fit(FontRenderer font, String text, int limit) {
        if (limit <= 0) return "";
        if (font.getStringWidth(text) <= limit) return text;
        int dots = font.getStringWidth("...");
        if (limit <= dots) return font.trimStringToWidth(text, limit);
        return font.trimStringToWidth(text, limit - dots) + "...";
    }

    public static void tooltip(Minecraft mc, int screenW, int screenH, int mx, int my, String tip) {
        if (tip == null || tip.isEmpty()) return;
        var font = mc.fontRenderer;
        int limit = Math.max(12, Math.min(256, screenW - 18));
        List<String> lines = font.listFormattedStringToWidth(tip.replace("\\n", "\n"), limit);
        int w = 0;
        for (String line : lines) w = Math.max(w, font.getStringWidth(line));
        w += 10;
        int h = lines.size() * 10 + 5;
        int tx = mx + 8;
        if (tx + w > screenW - 4) tx = mx - w - 8;
        tx = Math.max(4, Math.min(screenW - 4 - w, tx));
        int ty = my - h - 2;
        if (ty < 4) ty = my + 15;
        ty = Math.max(4, Math.min(ty, screenH - h - 4));
        EditorStyle.panel(tx, ty, w, h, AQUA);
        for (int i = 0; i < lines.size(); i++) {
            font.drawStringWithShadow(lines.get(i), tx + 5, ty + 3 + i * 10, i == 0 ? ICE : 0xffcfd8e3);
        }
    }

    public static void focus(int x, int y, int w, int h) {
        drawRect(x - 1, y - 1, x + w + 1, y, ICE);
        drawRect(x - 1, y + h, x + w + 1, y + h + 1, ICE);
        drawRect(x - 1, y, x, y + h, ICE);
        drawRect(x + w, y, x + w + 1, y + h, ICE);
    }

    public static void right(FontRenderer font, String value, int x, int y, int color) {
        font.drawString(value, x - font.getStringWidth(value), y, color);
    }

    public static void rightShadow(FontRenderer font, String value, int x, int y, int color) {
        font.drawStringWithShadow(value, x - font.getStringWidth(value), y, color);
    }

    private static int darken(int argb, float factor) {
        int r = (int) (((argb >> 16) & 0xff) * factor);
        int g = (int) (((argb >> 8) & 0xff) * factor);
        int b = (int) ((argb & 0xff) * factor);
        return (r << 16) | (g << 8) | b;
    }

    protected static class Control extends GuiButton {

        protected final Runnable action;
        private final int color;
        protected final String tip;
        protected boolean active;

        protected Control(int id, int x, int y, int width, String label, int color, String tip, Runnable action) {
            super(id, x, y, width, 18, label);
            this.color = color;
            this.tip = tip;
            this.action = action;
        }

        @Override
        public void drawButton(Minecraft mc, int mouseX, int mouseY) {
            if (!visible) return;
            field_146123_n = mouseX >= xPosition && mouseX < xPosition + width
                && mouseY >= yPosition
                && mouseY < yPosition + height;
            EditorStyle.button(xPosition, yPosition, width, height, enabled, field_146123_n, active, color);
            int ink = !enabled ? 0xffa0a0a0 : field_146123_n ? 0xffffffa0 : active ? 0xffffffff : 0xffe0e0e0;
            if (enabled && color == RED && !active) ink = field_146123_n ? 0xffffaaaa : 0xffff7777;
            String label = EditorStyle.fit(mc.fontRenderer, displayString, width - 6);
            mc.fontRenderer.drawStringWithShadow(
                label,
                xPosition + (width - mc.fontRenderer.getStringWidth(label)) / 2,
                yPosition + 5,
                ink);
        }
    }
}
