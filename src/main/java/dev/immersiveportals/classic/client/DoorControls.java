package dev.immersiveportals.classic.client;

import static dev.immersiveportals.classic.editor.EditorStyle.text;

import java.nio.FloatBuffer;
import java.util.Objects;
import java.util.UUID;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Gui;
import net.minecraft.client.settings.KeyBinding;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.item.ItemStack;
import net.minecraft.world.World;
import net.minecraftforge.client.event.MouseEvent;
import net.minecraftforge.client.event.RenderGameOverlayEvent;
import net.minecraftforge.client.event.RenderWorldLastEvent;
import net.minecraftforge.common.MinecraftForge;

import org.lwjgl.BufferUtils;
import org.lwjgl.input.Keyboard;
import org.lwjgl.opengl.GL11;

import cpw.mods.fml.common.FMLCommonHandler;
import cpw.mods.fml.common.eventhandler.EventPriority;
import cpw.mods.fml.common.eventhandler.SubscribeEvent;
import cpw.mods.fml.common.gameevent.InputEvent;
import cpw.mods.fml.common.gameevent.TickEvent;
import dev.immersiveportals.classic.client.render.DoorPreview;
import dev.immersiveportals.classic.client.render.FormationEffects;
import dev.immersiveportals.classic.client.render.PortalCamera;
import dev.immersiveportals.classic.client.render.PortalCompatibility;
import dev.immersiveportals.classic.client.render.PortalRenderer;
import dev.immersiveportals.classic.config.PortalConfig;
import dev.immersiveportals.classic.core.math.Vec3D;
import dev.immersiveportals.classic.editor.DoorScreen;
import dev.immersiveportals.classic.editor.DoorToolScreen;
import dev.immersiveportals.classic.editor.EditorAccess;
import dev.immersiveportals.classic.editor.EditorStyle;
import dev.immersiveportals.classic.editor.PlacementSpace;
import dev.immersiveportals.classic.editor.PortalReport;
import dev.immersiveportals.classic.editor.ToolScroll;
import dev.immersiveportals.classic.editor.WandState;
import dev.immersiveportals.classic.frameless.DoorAim;
import dev.immersiveportals.classic.frameless.DoorFootprint;
import dev.immersiveportals.classic.frameless.DoorPanel;
import dev.immersiveportals.classic.frameless.DoorPlacement;
import dev.immersiveportals.classic.frameless.DoorReply.Status;
import dev.immersiveportals.classic.frameless.DoorRequest;
import dev.immersiveportals.classic.frameless.DoorRequest.Action;
import dev.immersiveportals.classic.frameless.DoorSettings;
import dev.immersiveportals.classic.frameless.DoorSite;
import dev.immersiveportals.classic.frameless.DoorSpace;
import dev.immersiveportals.classic.frameless.DoorTool;
import dev.immersiveportals.classic.frameless.DoorTool.Kind;
import dev.immersiveportals.classic.net.PortalNetwork;

public class DoorControls extends Gui {

    private static final DoorControls INSTANCE = new DoorControls();

    private final DoorPreview preview = new DoorPreview();
    private final LauncherPreview launcher = new LauncherPreview();
    private Vec3D impact;
    private final FloatBuffer matrices = BufferUtils.createFloatBuffer(16);
    private boolean pressed;
    private double awaiting;
    private int openingSlot;
    private long sequence;
    private long openingRequest;
    private DoorSite frozen;
    private DoorPreview.Target frameTarget;
    private DoorSite anchorAim;
    private int aimTick = -1;
    private World world;
    private int lastTick;
    private DoorPreview.Target target;
    private UUID ignore;
    private UUID partner;
    private boolean sampledLauncher;
    private boolean sampledConflict;
    private String toast;
    private double expires;
    private boolean traced;
    private DoorPlacementWatch watch;
    private final ToolScroll scroll = new ToolScroll();
    private int slot = -1;
    private Kind activeKind;
    private DoorSettings prediction;
    private int predictedRange;
    private double rangeUntil;
    private double predictedUntil;

    private DoorControls() {}

    public static void register() {
        MinecraftForge.EVENT_BUS.register(INSTANCE);
        FMLCommonHandler.instance()
            .bus()
            .register(INSTANCE);
    }

    public static void clear() {
        INSTANCE.resetTool();
        INSTANCE.preview.clear();
        INSTANCE.world = null;
        INSTANCE.slot = -1;
        INSTANCE.activeKind = null;
        FormationEffects.clear();
    }

    private void resetTool() {
        stopWatching();
        ignore = null;
        partner = null;
        endRequest();
        pressed = false;
        toast = null;
        resetPrediction();
    }

    private void stopWatching() {
        if (watch != null) watch.close();
        watch = null;
        invalidatePlacement();
    }

    private void invalidatePlacement() {
        target = null;
        frameTarget = null;
        impact = null;
        anchorAim = null;
        aimTick = -1;
        traced = false;
        launcher.clear();
    }

    protected static void portalChanged(UUID id) {
        if (INSTANCE.watch != null) INSTANCE.watch.portal(id);
    }

    public static void waitingChanged(DoorSite site, DoorFootprint footprint) {
        if (INSTANCE.watch != null) INSTANCE.watch.waiting(site, footprint);
    }

    private void resetPrediction() {
        launcher.clear();
        traced = false;
        prediction = null;
        predictedRange = 0;
        scroll.clear();
    }

    public static void use(EntityPlayer player, Kind kind) {
        request(
            player,
            kind,
            player.isSneaking() || Minecraft.getMinecraft().gameSettings.keyBindSneak.getIsKeyPressed());
    }

    public static void tune(EntityPlayer player) {
        request(player, Kind.TUNER, false);
    }

    private static void request(EntityPlayer player, Kind kind, boolean sneak) {
        var mc = Minecraft.getMinecraft();
        if (player != mc.thePlayer || mc.currentScreen != null) return;
        INSTANCE.syncWorld(mc);
        if (INSTANCE.pressed || INSTANCE.activeKind != kind || !EditorAccess.allowed()) return;
        Action action = switch (kind) {
            case ANCHOR -> sneak ? Action.CLEAR : Action.OPEN;
            case TUNER -> sneak ? Action.SELECT : Action.OPEN;
            case LAUNCHER -> sneak ? Action.CLEAR : Action.FIRE;
        };
        int slot = player.inventory.currentItem;
        long request = 0;
        if (action == Action.OPEN) {
            if (INSTANCE.awaiting > FormationEffects.time()) return;
            INSTANCE.openingSlot = slot;
            request = ++INSTANCE.sequence;
            INSTANCE.openingRequest = request;
            INSTANCE.awaiting = FormationEffects.time() + 3;
            if (kind == Kind.ANCHOR) {
                var tool = DoorTool.held(player);
                var aim = DoorAim.anchor(player, tool.settings(player.getHeldItem()));
                INSTANCE.frozen = aim == null ? null : aim.site();
            }
        }
        INSTANCE.launcher.clear();
        INSTANCE.traced = false;
        INSTANCE.pressed = true;
        PortalNetwork.sendToServer(new DoorRequest(action, slot, request, 0, DoorSettings.ANCHOR, null));
        player.swingItem();
    }

    public static void receive(Status result, long token, DoorPanel panel) {
        var mc = Minecraft.getMinecraft();
        if (mc.thePlayer == null) return;
        INSTANCE.syncWorld(mc);
        INSTANCE.invalidatePlacement();
        if (result == Status.PANEL) {
            if (mc.currentScreen instanceof DoorScreen current && current.session(panel.token())) return;
            var tool = DoorTool.held(mc.thePlayer);
            if (INSTANCE.openingRequest != token || INSTANCE.awaiting == 0
                || INSTANCE.awaiting < FormationEffects.time()
                || INSTANCE.openingSlot != mc.thePlayer.inventory.currentItem
                || panel.site()
                    .dimension() != mc.thePlayer.dimension
                || mc.currentScreen != null
                || tool == null
                || tool.kind() != (panel.tuning() ? Kind.TUNER : Kind.ANCHOR)) {
                if (INSTANCE.openingRequest == token) INSTANCE.endRequest();
                PortalNetwork.sendToServer(
                    new DoorRequest(
                        Action.CANCEL,
                        mc.thePlayer.inventory.currentItem,
                        panel.token(),
                        0,
                        panel.settings(),
                        null));
                return;
            }
            INSTANCE.endRequest();
            mc.displayGuiScreen(new DoorScreen(panel, INSTANCE.openingSlot));
            return;
        }
        if (mc.currentScreen instanceof DoorScreen screen && screen.result(token, result)) return;
        if (result == Status.FIRED) return;
        if (token != 0) {
            if (INSTANCE.openingRequest != token) return;
            INSTANCE.endRequest();
        }
        INSTANCE.notice(
            text(result == Status.MISSING && INSTANCE.activeKind == Kind.ANCHOR ? "anchor.empty" : result.key()));
    }

    private void endRequest() {
        traced = false;
        frozen = null;
        openingRequest = 0;
        awaiting = 0;
    }

    private void notice(String message) {
        toast = message;
        expires = FormationEffects.time() + 1.65;
    }

    public static String tunerNotification() {
        return INSTANCE.activeKind == Kind.TUNER && FormationEffects.time() < INSTANCE.expires ? INSTANCE.toast : null;
    }

    public static DoorSettings launcherSettings(ItemStack stack) {
        var tool = (DoorTool) stack.getItem();
        var player = Minecraft.getMinecraft().thePlayer;
        if (INSTANCE.prediction != null && FormationEffects.time() < INSTANCE.predictedUntil
            && player != null
            && stack == player.getHeldItem()
            && player.inventory.currentItem == INSTANCE.slot
            && DoorTool.selected(stack) == null) return INSTANCE.prediction;
        return tool.settings(stack);
    }

    private int launcherRange(ItemStack stack) {
        return predictedRange > 0 && FormationEffects.time() < rangeUntil ? predictedRange
            : DoorTool.launcherRange(stack);
    }

    private boolean hasSettings() {
        return activeKind == Kind.ANCHOR || activeKind == Kind.LAUNCHER;
    }

    private void openSettings(Minecraft mc) {
        if (!EditorAccess.allowed()) {
            notice(text("projector.denied"));
            return;
        }
        endRequest();
        mc.displayGuiScreen(new DoorToolScreen(mc.thePlayer.getHeldItem()));
    }

    public static void configure(int grid, DoorSettings settings, int range) {
        configure(grid, settings, range, DoorPlacement.SURFACE);
    }

    public static void configure(int grid, DoorSettings settings, int range, DoorPlacement placement) {
        var mc = Minecraft.getMinecraft();
        INSTANCE.syncWorld(mc);
        if (!INSTANCE.hasSettings() || !EditorAccess.allowed()) return;
        INSTANCE.resetPrediction();
        INSTANCE.invalidatePlacement();
        PortalNetwork.sendToServer(new DoorRequest(INSTANCE.slot, grid, settings, range, placement));
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public void keyInput(InputEvent.KeyInputEvent event) {
        var mc = Minecraft.getMinecraft();
        int key = Keyboard.getEventKey();
        if (!Keyboard.getEventKeyState() || key == Keyboard.KEY_NONE
            || !mc.inGameHasFocus
            || mc.currentScreen != null
            || key != mc.gameSettings.keyBindAttack.getKeyCode()) return;
        syncWorld(mc);
        if (!hasSettings() || !mc.gameSettings.keyBindAttack.isPressed()) return;
        KeyBinding.setKeyBindState(key, false);
        if (!Keyboard.isRepeatEvent()) openSettings(mc);
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public void wheel(MouseEvent event) {
        if (event.button < 0 && event.dwheel == 0) return;
        var mc = Minecraft.getMinecraft();
        syncWorld(mc);
        if (!hasSettings() || !mc.inGameHasFocus || mc.currentScreen != null) {
            scroll.clear();
            return;
        }
        var player = mc.thePlayer;
        if (event.button >= 0 && event.button - 100 == mc.gameSettings.keyBindAttack.getKeyCode()) {
            event.setCanceled(true);
            if (event.buttonstate) openSettings(mc);
            return;
        }
        if (activeKind != Kind.LAUNCHER || event.dwheel == 0 || !EditorAccess.allowed()) return;
        if (!Keyboard.isKeyDown(Keyboard.KEY_LMENU) && !Keyboard.isKeyDown(Keyboard.KEY_RMENU)) {
            scroll.clear();
            return;
        }
        event.setCanceled(true);
        var stack = player.getHeldItem();
        boolean ctrl = Keyboard.isKeyDown(Keyboard.KEY_LCONTROL) || Keyboard.isKeyDown(Keyboard.KEY_RCONTROL);
        boolean width = player.isSneaking() || mc.gameSettings.keyBindSneak.getIsKeyPressed();
        if (!ctrl && DoorTool.selected(stack) != null) {
            scroll.clear();
            notice(text("launcher.locked"));
            return;
        }
        int field = ctrl ? 2 : width ? 0 : 1;
        int steps = scroll.steps(field, event.dwheel);
        if (steps == 0) return;
        var current = launcherSettings(stack);
        if (ctrl) {
            int range = launcherRange(stack);
            int nextRange = DoorTool.limitRange(range + steps * 8);
            if (nextRange == range) {
                scroll.clear();
                return;
            }
            predictedRange = nextRange;
            rangeUntil = FormationEffects.time() + .6;
            traced = false;
            notice(text("launcher.range", nextRange));
            player.playSound("random.click", .35F, steps > 0 ? 1.25F : 0.9F);
            PortalNetwork.sendToServer(new DoorRequest(Action.RESIZE, slot, 0, nextRange, current, null));
            return;
        }
        var next = current.step(field, steps);
        if (current.equals(next)) {
            scroll.clear();
            return;
        }
        prediction = next;
        predictedUntil = FormationEffects.time() + .6;
        traced = false;
        notice(text("projector.size", next.width(), next.height()));
        float pitch = 1.18F - .36F * (next.width() * next.height() - 9) / 171F;
        player.playSound("random.orb", .50F, pitch);
        PortalNetwork.sendToServer(new DoorRequest(Action.RESIZE, slot, 0, 0, next, null));
    }

    @SubscribeEvent
    public void frame(TickEvent.RenderTickEvent event) {
        if (event.phase == TickEvent.Phase.START) {
            traced = false;
            var mc = Minecraft.getMinecraft();
            syncWorld(mc);
            FormationEffects.frame(mc, event.renderTickTime);
        }
    }

    @SubscribeEvent
    public void tick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        var mc = Minecraft.getMinecraft();
        syncWorld(mc);
        if (!mc.inGameHasFocus || mc.currentScreen != null) {
            if (mc.currentScreen == null) scroll.clear();
            else resetPrediction();
            if (mc.currentScreen != null && awaiting != 0) endRequest();
        }
        if (!mc.gameSettings.keyBindUseItem.getIsKeyPressed()) pressed = false;
        if (awaiting != 0 && FormationEffects.time() > awaiting) {
            endRequest();
            notice(text("door.timeout"));
        }
        if (activeKind != Kind.LAUNCHER) return;
        if (!EditorAccess.allowed()) {
            resetPrediction();
            return;
        }
        var stack = mc.thePlayer.getHeldItem();
        if (prediction != null && (FormationEffects.time() >= predictedUntil || DoorTool.selected(stack) != null
            || prediction.equals(((DoorTool) stack.getItem()).settings(stack)))) prediction = null;
        if (predictedRange != 0
            && (FormationEffects.time() >= rangeUntil || predictedRange == DoorTool.launcherRange(stack)))
            predictedRange = 0;
    }

    private void syncWorld(Minecraft mc) {
        var tool = DoorTool.held(mc.thePlayer);
        int nextSlot = mc.thePlayer == null ? -1 : mc.thePlayer.inventory.currentItem;
        Kind nextKind = tool == null ? null : tool.kind();
        if (world == mc.theWorld && nextSlot == slot && nextKind == activeKind) return;
        if (world != mc.theWorld) preview.clear();
        resetTool();
        world = mc.theWorld;
        activeKind = nextKind;
        slot = nextSlot;
    }

    /**
     * Cache only the collision report. The periodic refresh also catches silent changes in modded collision logic.
     */
    public static DoorPreview.Target inspect(Minecraft mc, DoorSite site, DoorSettings settings, boolean centered,
        UUID replacing) {
        return inspect(mc, site, settings, centered, replacing, null);
    }

    public static DoorPreview.Target inspect(Minecraft mc, DoorSite site, DoorSettings settings, boolean centered,
        UUID replacing, UUID partner) {
        return inspect(mc, site, settings, centered, replacing, partner, false);
    }

    public static DoorPreview.Target inspect(Minecraft mc, DoorSite site, DoorSettings settings, boolean centered,
        UUID replacing, UUID partner, boolean conflict) {
        if (site == null || mc.thePlayer == null || mc.theWorld == null) return null;
        var tool = DoorTool.held(mc.thePlayer);
        boolean launcher = tool != null && tool.kind() == Kind.LAUNCHER;
        var targetWorld = ClientPortals.terrain()
            .loadedWorld(mc, site.dimension(), site.x(), site.y(), site.z());
        if (INSTANCE.watch != null && INSTANCE.watch.world() != targetWorld) INSTANCE.stopWatching();
        if (targetWorld == null) return null;
        if (INSTANCE.watch == null) INSTANCE.watch = new DoorPlacementWatch(targetWorld);
        else if (INSTANCE.target != null && !INSTANCE.watch.current()) INSTANCE.invalidatePlacement();
        int tick = mc.thePlayer.ticksExisted;
        var previous = INSTANCE.target;
        if (mc.theWorld == INSTANCE.world && previous != null
            && previous.site()
                .equals(site)
            && previous.settings()
                .equals(settings)
            && centered == previous.centered()
            && INSTANCE.sampledLauncher == launcher
            && INSTANCE.sampledConflict == conflict
            && Objects.equals(INSTANCE.ignore, replacing)
            && Objects.equals(INSTANCE.partner, partner)
            && tick >= INSTANCE.lastTick
            && tick - INSTANCE.lastTick < 10) return previous;
        var center = INSTANCE.watch.sample(site, settings, centered, launcher);
        var nearby = ClientPortals.nearby(site.dimension(), center, DoorPlacementWatch.PLACEMENT_RADIUS);
        PlacementSpace space = DoorSpace.inspect(targetWorld, site, settings, centered, nearby, replacing);
        if (!space.overlap()
            && (conflict || FormationEffects.overlapsWaiting(site, settings, centered, replacing, partner)))
            space = new PlacementSpace(space.obstructions(), space.unknown(), true);
        boolean unsupported = !space.unknown() && site.mounted()
            && (site.horizontal() ? launcher && !DoorSpace.flat(targetWorld, site, settings, false)
                : !DoorSpace.wall(targetWorld, site, settings));
        INSTANCE.target = new DoorPreview.Target(site, settings, centered, space, unsupported);
        INSTANCE.sampledLauncher = launcher;
        INSTANCE.sampledConflict = conflict;
        INSTANCE.ignore = replacing;
        INSTANCE.partner = partner;
        INSTANCE.lastTick = tick;
        return INSTANCE.target;
    }

    /**
     * Share the current placement with overlays without repeating ray traces or consuming a second search budget.
     */
    public static DoorPreview.Target current(Minecraft mc) {
        if (mc.currentScreen instanceof DoorScreen screen) return EditorAccess.allowed() ? screen.preview() : null;
        if (mc.currentScreen != null || mc.gameSettings.hideGUI
            || INSTANCE.activeKind == null
            || INSTANCE.activeKind == Kind.TUNER) return null;
        if (INSTANCE.target != null && INSTANCE.watch != null && INSTANCE.watch.dirty()) INSTANCE.invalidatePlacement();
        if (!INSTANCE.traced) {
            var tool = DoorTool.held(mc.thePlayer);
            INSTANCE.frameTarget = tool == null || !EditorAccess.allowed() ? null : INSTANCE.trace(mc, tool);
            INSTANCE.traced = true;
        }
        return INSTANCE.frameTarget;
    }

    private DoorPreview.Target trace(Minecraft mc, DoorTool tool) {
        var player = mc.thePlayer;
        if (tool.kind() == Kind.LAUNCHER) {
            var stack = player.getHeldItem();
            var settings = launcherSettings(stack);
            var first = DoorTool.savedSite(stack);
            var shot = launcher.aim(player, settings, first, launcherRange(stack));
            var partner = DoorTool.selected(stack);
            var hit = shot == null ? null
                : inspect(mc, shot.site(), settings, DoorSite.centered(shot.site(), first), null, partner);
            var scene = hit == null ? null : watch.world();
            var landing = launcher.resolve(scene, player.ticksExisted, hit, first, partner);
            impact = launcher.shifted() ? shot.impact() : null;
            return landing;
        }
        var settings = tool.settings(player.getHeldItem());
        if (frozen != null && frozen.dimension() != player.dimension) frozen = null;
        if (frozen == null && (aimTick != player.ticksExisted || anchorAim == null
            || anchorAim.dimension() != player.dimension
            || anchorAim.floating())) {
            var aim = DoorAim.anchor(player, settings);
            anchorAim = aim == null ? null : aim.site();
            aimTick = player.ticksExisted;
        }
        var site = frozen == null ? anchorAim : frozen;
        return site == null || site.dimension() != player.dimension ? null
            : inspect(mc, site, settings, DoorSite.centered(site, null), null);
    }

    public static void renderThrough(Minecraft mc, float partialTicks, Vec3D eye) {
        renderThrough(mc, partialTicks, eye, mc.thePlayer != null ? mc.thePlayer.dimension : 0);
    }

    public static void renderThrough(Minecraft mc, float partialTicks, Vec3D eye, int viewDimension) {
        if (!PortalConfig.editorPreview || mc.theWorld == null || mc.thePlayer == null) return;
        INSTANCE.drawPreview(mc, partialTicks, eye, viewDimension);
    }

    @SubscribeEvent(priority = EventPriority.LOW)
    public void render(RenderWorldLastEvent event) {
        var mc = Minecraft.getMinecraft();
        if (mc.theWorld == null || mc.thePlayer == null
            || mc.renderViewEntity == null
            || PortalRenderer.isRenderingPortalView()
            || PortalCompatibility.renderingShadows()) return;
        if (FormationEffects.visible()) {
            var eye = PortalCamera.captureEye(mc.renderViewEntity, event.partialTicks, matrices);
            FormationEffects.draw(mc, event.partialTicks, eye);
        }
        drawPreview(mc, event.partialTicks, null, mc.thePlayer.dimension);
    }

    private void drawPreview(Minecraft mc, float partialTicks, Vec3D eye, int viewDimension) {
        var guide = PortalConfig.editorPreview ? current(mc) : null;
        if (!PortalConfig.editorPreview || FormationEffects.hidesPreview(guide == null ? null : guide.site(), ignore)) {
            preview.clear();
            return;
        }
        preview.render(mc, partialTicks, guide, eye, viewDimension, guide == null ? null : impact);
    }

    @SubscribeEvent
    public void hud(RenderGameOverlayEvent.Post event) {
        if (event.type != RenderGameOverlayEvent.ElementType.ALL || !PortalConfig.editorHud) return;
        var mc = Minecraft.getMinecraft();
        if (mc.thePlayer == null || mc.currentScreen != null
            || mc.gameSettings.hideGUI
            || mc.gameSettings.showDebugInfo) return;
        var tool = DoorTool.held(mc.thePlayer);
        if (tool == null || tool.kind() == Kind.TUNER) return;
        var guide = current(mc);
        boolean isLauncher = tool.kind() == Kind.LAUNCHER;
        boolean blocked = guide != null && (guide.blocked() || !guide.space()
            .clear());
        boolean unknown = guide == null || guide.space()
            .unknown();
        boolean checking = unknown || isLauncher && launcher.searching();
        String primary;
        String secondary = null;
        if (!EditorAccess.allowed()) {
            primary = text("ui.readOnly");
            secondary = text("projector.denied");
        } else if (toast != null && FormationEffects.time() < expires) {
            primary = toast;
        } else {
            var stack = mc.thePlayer.getHeldItem();
            var settings = isLauncher ? launcherSettings(stack) : tool.settings(stack);
            int range = isLauncher ? launcherRange(stack) : 0;
            primary = text("projector.size", settings.width(), settings.height());
            if (isLauncher) primary += "  ·  " + text("launcher.range", range);
            String status = unknown ? text("space.unchecked") : checking ? text("launcher.searching") : guide.status();
            int grid = DoorTool.grid(stack);
            primary += "  ·  " + status + "  ·  " + text("tool.snap", text(WandState.snapKey(grid), grid));
            var placement = DoorTool.floating(stack);
            if (placement.enabled()) {
                double distance = isLauncher ? Math.min(placement.distance(), range) : placement.distance();
                primary += "  ·  " + text("tool.distance") + " " + PortalReport.number(distance);
            }
            var saved = DoorTool.savedSite(stack);
            if (isLauncher && guide != null && launcher.shifted()) {
                var site = guide.site();
                secondary = text("launcher.landing", site.dimension(), site.x(), site.y(), site.z());
            } else if (saved != null) {
                secondary = text("shot.from", saved.dimension(), saved.x(), saved.y(), saved.z()) + "  ·  "
                    + text("shot.exit");
            } else {
                secondary = isLauncher ? text("launcher.hud")
                    : text("anchor.hudUse") + "  ·  " + text("anchor.hudClear");
            }
        }
        var font = mc.fontRenderer;
        int cx = event.resolution.getScaledWidth() / 2;
        int maxW = Math.min(360, event.resolution.getScaledWidth() - 24);
        primary = EditorStyle.fit(font, primary, maxW - 16);
        if (secondary != null) secondary = EditorStyle.fit(font, secondary, maxW - 16);
        int textW = font.getStringWidth(primary);
        if (secondary != null) textW = Math.max(textW, font.getStringWidth(secondary));
        int boxW = Math.max(104, textW + 16);
        int boxH = secondary != null ? 27 : 17;
        int x = cx - boxW / 2;
        int y = event.resolution.getScaledHeight() - 58 - boxH;
        int accent = checking ? EditorStyle.GOLD : blocked ? EditorStyle.RED : EditorStyle.AQUA;
        EditorStyle.panel(x, y, boxW, boxH, accent);
        font.drawStringWithShadow(
            primary,
            cx - font.getStringWidth(primary) / 2,
            y + 5,
            blocked || checking ? accent : EditorStyle.ICE);
        if (secondary != null) {
            font.drawStringWithShadow(secondary, cx - font.getStringWidth(secondary) / 2, y + 15, EditorStyle.MUTED);
        }
        GL11.glColor4f(1, 1, 1, 1);
    }
}
