package dev.immersiveportals.classic.editor;

import static dev.immersiveportals.classic.editor.EditorStyle.AQUA;
import static dev.immersiveportals.classic.editor.EditorStyle.GOLD;
import static dev.immersiveportals.classic.editor.EditorStyle.ICE;
import static dev.immersiveportals.classic.editor.EditorStyle.MINT;
import static dev.immersiveportals.classic.editor.EditorStyle.MUTED;
import static dev.immersiveportals.classic.editor.EditorStyle.text;

import java.util.UUID;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.FontRenderer;
import net.minecraft.client.gui.Gui;
import net.minecraft.client.settings.KeyBinding;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.item.ItemStack;
import net.minecraft.util.StatCollector;
import net.minecraftforge.client.event.MouseEvent;
import net.minecraftforge.client.event.RenderGameOverlayEvent;
import net.minecraftforge.client.event.RenderWorldLastEvent;
import net.minecraftforge.common.util.ForgeDirection;

import org.lwjgl.input.Keyboard;
import org.lwjgl.opengl.GL11;

import cpw.mods.fml.common.eventhandler.EventPriority;
import cpw.mods.fml.common.eventhandler.SubscribeEvent;
import cpw.mods.fml.common.gameevent.InputEvent;
import cpw.mods.fml.common.gameevent.TickEvent;
import cpw.mods.fml.relauncher.Side;
import cpw.mods.fml.relauncher.SideOnly;
import dev.immersiveportals.classic.api.PortalFace;
import dev.immersiveportals.classic.api.PortalGroup;
import dev.immersiveportals.classic.client.ClientPortals;
import dev.immersiveportals.classic.client.DoorControls;
import dev.immersiveportals.classic.client.render.FormationEffects;
import dev.immersiveportals.classic.client.render.PortalCompatibility;
import dev.immersiveportals.classic.client.render.PortalRenderer;
import dev.immersiveportals.classic.config.PortalConfig;
import dev.immersiveportals.classic.core.math.Vec3D;
import dev.immersiveportals.classic.core.portal.GroupRole;
import dev.immersiveportals.classic.core.portal.PortalFlags;
import dev.immersiveportals.classic.editor.EditorMessage.Action;
import dev.immersiveportals.classic.editor.PortalAnchor.Transform;
import dev.immersiveportals.classic.editor.WandState.Mode;
import dev.immersiveportals.classic.frameless.DoorAccess;
import dev.immersiveportals.classic.frameless.DoorEndpoint;
import dev.immersiveportals.classic.frameless.DoorTool;
import dev.immersiveportals.classic.item.CommandStick;
import dev.immersiveportals.classic.item.CommandStick.Preset;
import dev.immersiveportals.classic.net.PortalNetwork;

@SideOnly(Side.CLIENT)
public class EditorHud extends Gui {

    public static final KeyBinding TOGGLE_HUD_KEY = new KeyBinding(
        "key.ipclassic.tuner_hud",
        Keyboard.KEY_NONE,
        "key.categories.ipclassic");

    public enum GizmoMode {
        MOVE,
        ROTATE,
        SCALE
    }

    private record Grab(EntityPlayer player, int slot, int dimension, long stamp, Vec3D eye, Vec3D look) {

        private Grab(EntityPlayer player) {
            this(
                player,
                player.inventory.currentItem,
                player.dimension,
                UUID.randomUUID()
                    .getLeastSignificantBits(),
                PortalAnchor.eye(player),
                WandGeometry.look(player));
        }

        private boolean active(Minecraft mc) {
            return mc.thePlayer == player && player.dimension == dimension
                && player.inventory.currentItem == slot
                && mc.inGameHasFocus
                && holdingWand(mc);
        }

        private boolean moved() {
            return look.distanceSquaredTo(WandGeometry.look(player)) >= .0001
                || eye.distanceSquaredTo(PortalAnchor.eye(player)) >= .125 * .125;
        }
    }

    private record Adjustment(int slot, int dimension, ItemStack original, long until, WandState target) {}

    private static Adjustment adjustment;
    private static Grab grab;
    private static boolean holdingUse;
    private static int placementRotX;
    private static int placementYaw;
    private static int placementRotZ;
    private static double placementOffX;
    private static double placementOffY;
    private static double placementOffZ;
    private static int gizmoAxis = 1; // 0=X, 1=Y, 2=Z
    private static GizmoMode gizmoMode = GizmoMode.ROTATE;
    private static final PlacementPreview PLACEMENT = new PlacementPreview();
    private static WandState heldState;
    private static WandPreview prepared;
    private static PlacementSpace preparedSpace;
    private final ToolScroll scroll = new ToolScroll();
    private int toolSlot = -1;

    public static int placementRotX() {
        return placementRotX;
    }

    public static int placementYaw() {
        return placementYaw;
    }

    public static int placementRotZ() {
        return placementRotZ;
    }

    public static double placementOffX() {
        return placementOffX;
    }

    public static double placementOffY() {
        return placementOffY;
    }

    public static double placementOffZ() {
        return placementOffZ;
    }

    public static Transform placementTransform() {
        return new Transform(
            placementRotX,
            placementYaw,
            placementRotZ,
            new Vec3D(placementOffX, placementOffY, placementOffZ));
    }

    public static int gizmoAxis() {
        return gizmoAxis;
    }

    public static GizmoMode gizmoMode() {
        return gizmoMode;
    }

    public static boolean gizmoRotate() {
        return gizmoMode == GizmoMode.ROTATE;
    }

    public static void setGizmoMode(GizmoMode mode) {
        gizmoMode = mode;
    }

    public static void cycleGizmoMode() {
        var modes = GizmoMode.values();
        gizmoMode = modes[(gizmoMode.ordinal() + 1) % modes.length];
    }

    public static void toggleGizmoMode() {
        cycleGizmoMode();
    }

    public static void setGizmoAxis(int axis) {
        gizmoAxis = Math.floorMod(axis, 3);
    }

    public static void cycleGizmoAxis() {
        gizmoAxis = (gizmoAxis + 1) % 3;
    }

    public static void setPlacementRot(int x, int y, int z) {
        placementRotX = Math.floorMod(x, 360);
        placementYaw = Math.floorMod(y, 360);
        placementRotZ = Math.floorMod(z, 360);
    }

    public static void stepPlacementAxis(int axis, int delta) {
        switch (axis) {
            case 0 -> placementRotX = Math.floorMod(placementRotX + delta, 360);
            case 2 -> placementRotZ = Math.floorMod(placementRotZ + delta, 360);
            default -> placementYaw = Math.floorMod(placementYaw + delta, 360);
        }
    }

    public static void stepPlacementOffset(int axis, double delta) {
        switch (axis) {
            case 0 -> placementOffX = clampOffset(placementOffX + delta);
            case 1 -> placementOffY = clampOffset(placementOffY + delta);
            default -> placementOffZ = clampOffset(placementOffZ + delta);
        }
    }

    public static void resize(WandState state, int axis, double step) {
        if (state.pending() || !EditorAccess.allowed()) return;
        double width = axis == 1 ? state.width() : limitedSize(state.width() + step);
        double height = axis == 0 ? state.height() : limitedSize(state.height() + step);
        if (state.width() == width && state.height() == height) return;
        configure(state, width, height, state.flat(), state.mode(), state.grid(), state.drag());
    }

    private static double limitedSize(double value) {
        return Math.max(PortalEdit.MIN_SIZE, Math.min(PortalGroup.MAX_SIZE, value));
    }

    private static double clampOffset(double v) {
        return Math.max(-Transform.MAX_OFFSET, Math.min(Transform.MAX_OFFSET, Math.round(v * 16.0) / 16.0));
    }

    public static void stepPlacementYaw(int delta) {
        placementYaw = Math.floorMod(placementYaw + delta, 360);
    }

    public static void resetPlacementYaw() {
        placementRotX = 0;
        placementYaw = 0;
        placementRotZ = 0;
        placementOffX = 0;
        placementOffY = 0;
        placementOffZ = 0;
    }

    private static PortalFace aimed(EntityPlayer player) {
        var nearby = ClientPortals.nearby(player.dimension, PortalAnchor.eye(player), PortalAnchor.RANGE);
        return PortalAnchor.select(player, nearby, false);
    }

    public static boolean targetsDoor(EntityPlayer player, ItemStack stack, PortalFace selected, boolean air,
        boolean sneak) {
        if (FormationEffects.aimedWaiting(player, selected)) return true;
        if (selected != null || !air) return false;
        var id = DoorTool.selected(stack);
        if (id == null) return false;
        if (sneak) return true;
        var linked = ClientPortals.face(id, GroupRole.PRIMARY);
        var remembered = linked == null ? FormationEffects.waiting(player, id, DoorTool.savedSite(stack))
            : DoorEndpoint.from(linked.group(), false);
        return DoorAccess.remembered(player, remembered) != null;
    }

    public static boolean canTune(EntityPlayer player, PortalFace face) {
        if (face == null || !player.getUniqueID()
            .equals(
                face.group()
                    .primary()
                    .owner()))
            return false;
        var endpoint = DoorEndpoint.from(face.group(), PortalAnchor.atExit(face.role()));
        return endpoint != null && !endpoint.launcher();
    }

    public static void use(EntityPlayer player, ItemStack stack, int x, int y, int z, ForgeDirection face) {
        useTuner(player, stack, x, y, z, face);
    }

    public static void useTuner(EntityPlayer player, ItemStack stack, int x, int y, int z, ForgeDirection face) {
        Minecraft client = Minecraft.getMinecraft();
        if (client.thePlayer != player || client.currentScreen != null || holdingUse) return;
        holdingUse = true;
        var state = current(stack);
        boolean quick = state.mode() == Mode.QUICK || state.move() != null;
        boolean sneak = sneaking(client);
        boolean allowed = EditorAccess.allowed();
        boolean inspect = !state.pending() && (quick || sneak || !allowed);
        var selected = inspect ? aimed(player) : null;
        if (allowed && inspect
            && (targetsDoor(player, stack, selected, face == ForgeDirection.UNKNOWN, sneak)
                || !sneak && canTune(player, selected))) {
            DoorControls.use(player, DoorTool.Kind.TUNER);
            return;
        }
        if (!allowed || sneak || selected != null) {
            client.displayGuiScreen(new EditorScreen(state, selected, !allowed || sneak));
            return;
        }
        if (state.mode() == Mode.DRAG && !state.pending()) {
            grab = new Grab(player);
            PortalNetwork.sendToServer(EditorMessage.grab(state, grab.stamp(), moveOnly()));
        } else {
            var transform = placementTransform();
            PortalNetwork.sendToServer(
                quick ? EditorMessage.place(state, x, y, z, face, transform) : EditorMessage.point(state, transform));
        }
        if (face == ForgeDirection.UNKNOWN) player.swingItem();
    }

    private static boolean holdingWand(Minecraft mc) {
        if (mc.thePlayer == null || mc.currentScreen != null) return false;
        return DoorTool.isTuner(mc.thePlayer.getHeldItem());
    }

    @SubscribeEvent
    public void tick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        var mc = Minecraft.getMinecraft();
        int slot = holdingWand(mc) && mc.inGameHasFocus ? mc.thePlayer.inventory.currentItem : -1;
        if (adjustment != null && (mc.thePlayer == null || mc.thePlayer.inventory.currentItem != adjustment.slot()
            || mc.thePlayer.dimension != adjustment.dimension()
            || !DoorTool.isTuner(mc.thePlayer.getHeldItem())
            || !EditorAccess.allowed()
            || Minecraft.getSystemTime() >= adjustment.until())) adjustment = null;
        if (grab != null && !grab.active(mc)) grab = null;
        if (slot != toolSlot || slot < 0) {
            scroll.clear();
            if (grab == null) holdingUse = false;
            toolSlot = slot;
        }
        if (!mc.gameSettings.keyBindUseItem.getIsKeyPressed()) holdingUse = false;
        /*
         * Send the release after vanilla has sent this tick's position and look.
         */
        if (grab != null && !holdingUse) {
            if (grab.moved()) PortalNetwork.sendToServer(EditorMessage.release(grab.stamp(), false));
            grab = null;
        }
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public void keyInput(InputEvent.KeyInputEvent event) {
        var mc = Minecraft.getMinecraft();
        int code = Keyboard.getEventKey();
        if (code == Keyboard.KEY_NONE) return;
        if (!Keyboard.getEventKeyState()) {
            if (code == mc.gameSettings.keyBindUseItem.getKeyCode()) holdingUse = false;
            return;
        }
        var toggle = TOGGLE_HUD_KEY;
        if (code == toggle.getKeyCode() && toggle.isPressed()) {
            if (holdingWand(mc) && mc.inGameHasFocus && !Keyboard.isRepeatEvent()) {
                mc.displayGuiScreen(new TunerHudScreen());
            }
            return;
        }
        if (!holdingWand(mc) || !mc.inGameHasFocus) return;
        boolean pick = code == mc.gameSettings.keyBindPickBlock.getKeyCode();
        var binding = pick ? mc.gameSettings.keyBindPickBlock : mc.gameSettings.keyBindAttack;
        if (code != binding.getKeyCode() || !binding.isPressed()) return;
        KeyBinding.setKeyBindState(code, false);
        if (!Keyboard.isRepeatEvent()) toolAction(mc, pick, 0);
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public void mouse(MouseEvent event) {
        var mc = Minecraft.getMinecraft();
        if (event.button < 0 && event.dwheel == 0) return;
        int code = event.button - 100;
        if (event.button >= 0 && !event.buttonstate && code == mc.gameSettings.keyBindUseItem.getKeyCode()) {
            holdingUse = false;
        }
        if (!holdingWand(mc) || !mc.inGameHasFocus) return;
        if (event.button >= 0 && code == TOGGLE_HUD_KEY.getKeyCode()) {
            event.setCanceled(true);
            if (event.buttonstate) mc.displayGuiScreen(new TunerHudScreen());
            return;
        }
        if (event.dwheel != 0) {
            if (!EditorAccess.allowed() || !sneaking(mc) && !controlDown() && !altDown()) {
                scroll.clear();
                return;
            }
            event.setCanceled(true);
            toolAction(mc, false, event.dwheel);
            return;
        }
        boolean pick = code == mc.gameSettings.keyBindPickBlock.getKeyCode();
        if (!pick && code != mc.gameSettings.keyBindAttack.getKeyCode()) return;
        event.setCanceled(true);
        if (event.buttonstate) toolAction(mc, pick, 0);
    }

    private static boolean controlDown() {
        return Keyboard.isKeyDown(Keyboard.KEY_LCONTROL) || Keyboard.isKeyDown(Keyboard.KEY_RCONTROL);
    }

    private static boolean altDown() {
        return Keyboard.isKeyDown(Keyboard.KEY_LMENU) || Keyboard.isKeyDown(Keyboard.KEY_RMENU);
    }

    public static boolean moveOnly() {
        return altDown() && Minecraft.getMinecraft().currentScreen == null;
    }

    private static boolean sneaking(Minecraft mc) {
        return mc.thePlayer.isSneaking() || mc.gameSettings.keyBindSneak.getIsKeyPressed();
    }

    private void toolAction(Minecraft mc, boolean pick, int wheel) {
        var state = current(mc.thePlayer.getHeldItem());
        if (!EditorAccess.allowed()) {
            if (!pick && wheel == 0)
                mc.displayGuiScreen(new EditorScreen(state, state.pending() ? null : aimed(mc.thePlayer), true));
            return;
        }
        boolean ctrl = controlDown();
        boolean alt = altDown();
        boolean fine = sneaking(mc);
        if (wheel == 0) scroll.clear();
        if (grab != null && wheel == 0 && (!pick || fine && !ctrl && !alt) && grab.active(mc)) {
            PortalNetwork.sendToServer(EditorMessage.release(grab.stamp(), true));
            grab = null;
            return;
        }
        if (pick) {
            if (ctrl) {
                cycleGizmoMode();
                mc.thePlayer.playSound("random.click", 0.3F, 1.4F);
            } else if (alt) {
                cycleGizmoAxis();
                mc.thePlayer.playSound("random.click", 0.3F, 1.2F);
            } else if (fine) {
                PortalNetwork.sendToServer(new EditorMessage(Action.UNDO, state, null));
            } else if (!state.pending()) {
                var target = aimed(mc.thePlayer);
                if (target != null) {
                    var bounds = target.portal()
                        .shape()
                        .bounds();
                    boolean flat = Math.abs(
                        target.portal()
                            .frame()
                            .normal()
                            .y())
                        > 0.5;
                    configure(
                        state,
                        limitedSize(bounds.width()),
                        limitedSize(bounds.height()),
                        flat,
                        state.mode(),
                        state.grid(),
                        state.drag());
                    mc.thePlayer.playSound("random.orb", 0.35F, 1.35F);
                }
            }
            return;
        }
        if (wheel != 0) {
            int control = ctrl ? 2 + gizmoMode.ordinal() * 6 + gizmoAxis * 2 + (fine ? 1 : 0) : alt ? 1 : 0;
            int dir = scroll.steps(control, wheel);
            if (dir == 0) return;
            if (ctrl) {
                switch (gizmoMode) {
                    case MOVE -> stepPlacementOffset(gizmoAxis, dir * (fine ? 0.125 : 0.25));
                    case ROTATE -> stepPlacementAxis(gizmoAxis, dir * (fine ? 15 : 45));
                    case SCALE -> {
                        if (state.pending()) return;
                        resize(state, gizmoAxis, dir * (fine ? 0.25 : 0.5));
                    }
                }
            } else if (alt) {
                setGizmoAxis(gizmoAxis + dir);
            } else {
                configure(state, state.mode(), WandState.nextGrid(state.activeGrid(), dir));
            }
            mc.thePlayer.playSound("random.click", 0.25F, ctrl ? 1.35F : 1.15F);
        } else if (fine && !state.pending()) {
            var modes = Mode.values();
            configure(
                state,
                modes[(state.mode()
                    .ordinal() + 1) % modes.length],
                state.grid());
            mc.thePlayer.playSound("random.click", 0.25F, 0.95F);
        } else if (state.pending()) {
            PortalNetwork.sendToServer(new EditorMessage(Action.UNDO, state, null));
        } else {
            var target = aimed(mc.thePlayer);
            mc.displayGuiScreen(new EditorScreen(state, target, target == null));
        }
    }

    private static void configure(WandState state, Mode mode, int grid) {
        configure(state, state.width(), state.height(), state.flat(), mode, grid, state.drag());
    }

    protected static void configure(WandState state, double width, double height, boolean flat, Mode mode, int grid,
        WandState.Drag drag) {
        var player = Minecraft.getMinecraft().thePlayer;
        if (!EditorAccess.allowed() || player == null || !DoorTool.isTuner(player.getHeldItem())) return;
        var message = new EditorMessage(Action.SETUP, state, null).settings(width, height, flat)
            .tool(mode, grid);
        if (EditorAccess.supported() || !drag.equals(state.drag())) message.drag(drag);
        PortalNetwork.sendToServer(message);
        adjustment = null;
        heldState = null;
        prepared = null;
        if (!EditorAccess.supported() || state.pending() && state.mode() != mode) return;
        var next = state.configured(width, height, flat, mode, grid, drag);
        adjustment = new Adjustment(
            player.inventory.currentItem,
            player.dimension,
            player.getHeldItem(),
            Minecraft.getSystemTime() + 600,
            next);
    }

    protected static WandState current(ItemStack stack) {
        var actual = WandState.read(stack);
        if (adjustment == null) return actual;
        var player = Minecraft.getMinecraft().thePlayer;
        var target = adjustment.target();
        if (player.inventory.currentItem == adjustment.slot() && player.dimension == adjustment.dimension()
            && actual.stamp() == target.stamp()
            && (stack == adjustment.original() || !actual.equals(target))) return target;
        adjustment = null;
        return actual;
    }

    @SubscribeEvent
    public void frame(TickEvent.RenderTickEvent event) {
        if (event.phase == TickEvent.Phase.START) {
            heldState = null;
            prepared = null;
            preparedSpace = null;
        }
    }

    protected static WandState state(Minecraft mc) {
        if (heldState == null) heldState = current(mc.thePlayer.getHeldItem());
        return heldState;
    }

    private static void prepare(Minecraft mc) {
        if (prepared != null) return;
        prepared = WandPreview.capture(mc, state(mc));
        preparedSpace = PLACEMENT.check(mc, prepared);
    }

    public static void drawTuner(Minecraft mc, int width, int height, int mx, int my, boolean interactive) {
        if (mc.thePlayer == null || !DoorTool.isTuner(mc.thePlayer.getHeldItem())) return;
        prepare(mc);
        TunerHudPanel.draw(mc, width, height, mx, my, interactive, prepared, preparedSpace);
    }

    public static void renderThrough(Minecraft mc, float partialTicks, Vec3D eye) {
        if (mc.thePlayer != null) renderThrough(mc, partialTicks, eye, mc.thePlayer.dimension);
    }

    public static void renderThrough(Minecraft mc, float partialTicks, Vec3D eye, int dimension) {
        if (!PortalConfig.editorPreview || mc.thePlayer == null
            || mc.gameSettings.hideGUI
            || mc.currentScreen != null && !(mc.currentScreen instanceof TunerHudScreen)
            || !DoorTool.isTuner(mc.thePlayer.getHeldItem())) return;
        var state = state(mc);
        boolean local = dimension == mc.thePlayer.dimension;
        if (local) prepare(mc);
        else if (!WandPreview.hasDraft(state, dimension)) return;
        try (var grid = new WandGrid(mc, partialTicks, state.activeGrid(), eye)) {
            if (local) prepared.render(mc.thePlayer, grid, preparedSpace);
            else WandPreview.renderDraft(state, dimension, grid);
        }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public void preview(RenderWorldLastEvent event) {
        Minecraft mc = Minecraft.getMinecraft();
        if (!PortalConfig.editorPreview || mc.thePlayer == null
            || mc.gameSettings.hideGUI
            || PortalRenderer.isRenderingPortalView()
            || PortalCompatibility.renderingShadows()
            || mc.renderViewEntity == null) return;
        if (mc.currentScreen instanceof EditorScreen editor) {
            var draft = editor.worldDraft();
            if (draft != null) {
                try (var grid = new WandGrid(mc, event.partialTicks, 1)) {
                    grid.opening(draft, editor.draftColor(), true);
                }
            }
            return;
        }
        if (mc.currentScreen != null && !(mc.currentScreen instanceof TunerHudScreen)) return;
        var stack = mc.thePlayer.getHeldItem();
        if (stack == null) return;
        if (DoorTool.isTuner(stack)) {
            prepare(mc);
            try (var grid = new WandGrid(
                mc,
                event.partialTicks,
                prepared.state()
                    .activeGrid())) {
                prepared.render(mc.thePlayer, grid, preparedSpace);
            }
        } else if (stack.getItem() instanceof CommandStick && Preset.read(stack) == Preset.PROBE
            && !mc.thePlayer.isSneaking()) {
                var face = aimed(mc.thePlayer);
                if (face == null) return;
                var probe = PassageProbe.aimed(mc.thePlayer, face);
                if (probe == null) return;
                try (var grid = new WandGrid(mc, event.partialTicks, 1)) {
                    grid.footprint(probe, face);
                }
            }
    }

    @SubscribeEvent
    public void overlay(RenderGameOverlayEvent.Post event) {
        if (event.type != RenderGameOverlayEvent.ElementType.ALL) return;
        Minecraft mc = Minecraft.getMinecraft();
        if (!PortalConfig.editorHud || mc.thePlayer == null
            || mc.currentScreen != null
            || mc.gameSettings.hideGUI
            || mc.gameSettings.showDebugInfo) return;
        var held = mc.thePlayer.getHeldItem();
        if (held == null) return;
        if (held.getItem() instanceof CommandStick) {
            stick(mc, event, Preset.read(held));
        } else if (DoorTool.isTuner(held)) {
            drawTuner(mc, event.resolution.getScaledWidth(), event.resolution.getScaledHeight(), -1, -1, false);
        }
    }

    private static void stick(Minecraft mc, RenderGameOverlayEvent.Post event, Preset preset) {
        var player = mc.thePlayer;
        boolean cycle = player.isSneaking();
        var face = !cycle && preset.needsPortal() ? aimed(player) : null;
        boolean missing = !cycle && preset.needsPortal() && face == null;
        int accent = missing || player.isUsingItem() ? GOLD : AQUA;
        String title = StatCollector.translateToLocal(preset.key());
        String detail;
        if (!EditorAccess.allowed() || face != null && face.group()
            .attached()) {
            hudOverlay(mc, event, title, GOLD, -1, 0, text("ui.readOnly"), text("ui.noEdit"), GOLD, null);
            return;
        }
        if (cycle) {
            detail = text(
                "stick.next",
                StatCollector.translateToLocal(
                    preset.next()
                        .key()));
        } else if (missing) {
            detail = text("grid.select");
        } else if (face != null && preset == Preset.PROBE) {
            var probe = PassageProbe.aimed(player, face);
            detail = probe == null ? text("grid.select")
                : probe.coordinates() + "  "
                    + text(probe.directionKey())
                    + "  "
                    + text(probe.covers(face) ? "probe.full" : "probe.clipped");
        } else if (face != null) {
            var group = face.group();
            var spec = group.primary();
            Boolean enabled = switch (preset) {
                case TRAVEL -> spec.hasFlag(PortalFlags.TELEPORTABLE);
                case INTERACT -> spec.hasFlag(PortalFlags.INTERACTABLE);
                case RETURN -> group.twoWay();
                case BOTH_FACES -> group.twoSided();
                default -> null;
            };
            if (enabled != null && (spec.hasFlag(PortalFlags.FRAME_BOUND)
                || spec.hasFlag(PortalFlags.MIRROR) && preset != Preset.BOTH_FACES)) {
                var reason = spec.hasFlag(PortalFlags.FRAME_BOUND) ? "ui.boundHint"
                    : preset == Preset.INTERACT ? "error.mirrorOption" : "error.mirrorTravel";
                hudOverlay(mc, event, title, GOLD, -1, 0, text(reason), text("stick.switch"), GOLD, null);
                return;
            }
            detail = "#" + PortalEdit.shortId(group)
                + "  "
                + (enabled == null
                    ? text("hud.route", group.dimension(), spec.targetDimension(), PortalReport.number(spec.scale()))
                    : text(enabled ? "ui.on" : "ui.off") + " -> " + text(enabled ? "ui.off" : "ui.on"));
        } else if (preset == Preset.STATS) {
            var stats = ClientPortals.stats();
            detail = text("stick.totals", stats.crossings(), stats.denied());
        } else {
            detail = text("stick.listHint");
        }
        String action = text(cycle ? "stick.choose" : player.isUsingItem() ? "stick.release" : "stick.run");
        String hint = text("stick.switch");
        hudOverlay(mc, event, title, accent, -1, 0, detail, action, player.isUsingItem() ? GOLD : ICE, hint);
    }

    /**
     * Renders a compact, bottom-center Minecraft actionbar/tooltip-styled HUD overlay above the hotbar.
     */
    private static void hudOverlay(Minecraft mc, RenderGameOverlayEvent.Post event, String header, int accent, int step,
        int parts, String primary, String secondary, int secondaryColor, String hint) {
        var font = mc.fontRenderer;
        int maxW = Math.min(260, event.resolution.getScaledWidth() - 24);
        String lineHeader = EditorStyle.fit(font, header, maxW - 14);
        String linePrimary = primary == null || primary.isEmpty() ? null : EditorStyle.fit(font, primary, maxW - 14);
        String lineSecondary = secondary == null || secondary.isEmpty() ? null
            : EditorStyle.fit(font, secondary, maxW - 14);
        String lineHint = hint == null || hint.isEmpty() ? null : EditorStyle.fit(font, hint, maxW - 14);

        int textW = font.getStringWidth(lineHeader);
        if (linePrimary != null) textW = Math.max(textW, font.getStringWidth(linePrimary));
        if (lineSecondary != null) textW = Math.max(textW, font.getStringWidth(lineSecondary));
        if (lineHint != null) textW = Math.max(textW, font.getStringWidth(lineHint));

        int boxW = Math.min(maxW, Math.max(120, textW + 16));
        int lines = 1 + (linePrimary != null ? 1 : 0) + (lineSecondary != null ? 1 : 0) + (lineHint != null ? 1 : 0);
        int barExtra = parts > 0 ? 5 : 0;
        int boxH = 10 + lines * 10 + barExtra;

        int cx = event.resolution.getScaledWidth() / 2;
        int x = cx - boxW / 2;
        int y = event.resolution.getScaledHeight() - 56 - boxH;

        EditorStyle.panel(x, y, boxW, boxH, accent);
        int curY = y + 5;
        drawCentered(font, lineHeader, cx, curY, accent);
        curY += 10;
        if (parts > 0) {
            int barW = boxW - 18;
            int barX = x + 9;
            for (int i = 0; i < parts; i++) {
                int from = barX + i * barW / parts;
                int to = barX + (i + 1) * barW / parts - 2;
                if (to <= from) to = from + 1;
                int segColor = i < step ? MINT : i == step ? accent : 0xff3b3b48;
                drawRect(from, curY, to, curY + 2, segColor);
            }
            curY += barExtra;
        }
        if (linePrimary != null) {
            drawCentered(font, linePrimary, cx, curY, ICE);
            curY += 10;
        }
        if (lineSecondary != null) {
            drawCentered(font, lineSecondary, cx, curY, secondaryColor);
            curY += 10;
        }
        if (lineHint != null) {
            drawCentered(font, lineHint, cx, curY, MUTED);
        }
        GL11.glColor4f(1, 1, 1, 1);
    }

    private static void drawCentered(FontRenderer font, String text, int cx, int y, int color) {
        font.drawStringWithShadow(text, cx - font.getStringWidth(text) / 2, y, color);
    }
}
