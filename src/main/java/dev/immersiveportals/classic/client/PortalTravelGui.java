package dev.immersiveportals.classic.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.entity.EntityClientPlayerMP;
import net.minecraft.client.gui.GuiChat;
import net.minecraft.client.gui.GuiControls;
import net.minecraft.client.gui.GuiIngameMenu;
import net.minecraft.client.gui.GuiLanguage;
import net.minecraft.client.gui.GuiOptions;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.gui.GuiScreenOptionsSounds;
import net.minecraft.client.gui.GuiScreenResourcePacks;
import net.minecraft.client.gui.GuiShareToLan;
import net.minecraft.client.gui.GuiSleepMP;
import net.minecraft.client.gui.GuiSnooper;
import net.minecraft.client.gui.GuiVideoSettings;
import net.minecraft.client.gui.ScreenChatOptions;
import net.minecraft.client.gui.inventory.GuiContainer;
import net.minecraft.client.gui.inventory.GuiContainerCreative;
import net.minecraft.client.gui.inventory.GuiInventory;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.inventory.Container;
import net.minecraft.inventory.ContainerPlayer;
import net.minecraft.item.ItemStack;
import net.minecraft.network.play.server.S08PacketPlayerPosLook;
import net.minecraft.util.MovementInputFromOptions;

import dev.immersiveportals.classic.editor.EditorScreen;
import dev.immersiveportals.classic.editor.TunerHudScreen;
import dev.immersiveportals.classic.travel.PortalMotion;
import dev.immersiveportals.classic.travel.TravelMessage;

public class PortalTravelGui {

    public record CreativeView(int tab, String query, int cursor, int selection, float scroll) {}

    public interface PersistentScreen {

        boolean ipclassic$keepScreen(EntityClientPlayerMP player);
    }

    public interface ActiveUse {

        void ipclassic$carryUse(EntityClientPlayerMP source);

        void ipclassic$syncUse(ItemStack previous, ItemStack[] contents);
    }

    public interface DeferredResult {

        void ipclassic$deferRecipe(ContainerPlayer menu);
    }

    public interface MovementHistory {

        void ipclassic$carryMovementHistory(EntityClientPlayerMP previous, boolean controlsRestored);

        default void ipclassic$acknowledgePosition(S08PacketPlayerPosLook packet, PortalMotion step, boolean ready) {}
    }

    public interface CreativeState {

        CreativeView ipclassic$captureView();

        default void ipclassic$prepareView(CreativeView view) {}

        void ipclassic$restoreView(CreativeView view);

        default void ipclassic$detach(Container inventory) {}
    }

    private record Hud(float health, float absorption, int food, float saturation, float progress, int level,
        int total) {

        private Hud(EntityPlayer player) {
            this(
                player.getHealth(),
                player.getAbsorptionAmount(),
                player.getFoodStats()
                    .getFoodLevel(),
                player.getFoodStats()
                    .getSaturationLevel(),
                player.experience,
                player.experienceLevel,
                player.experienceTotal);
        }

        private void restore(EntityPlayer player) {
            player.setHealth(health);
            player.setAbsorptionAmount(absorption);
            player.getFoodStats()
                .setFoodLevel(food);
            player.getFoodStats()
                .setFoodSaturationLevel(saturation);
            player.experience = progress;
            player.experienceLevel = level;
            player.experienceTotal = total;
        }
    }

    /**
     * Preserve the previous input sample across S07 so held keys do not appear newly pressed.
     */
    private record Controls(float forward, float strafe, boolean jump, boolean sneak, int sprintTicks) {

        private static boolean standard(EntityClientPlayerMP player) {
            return player.ridingEntity == null && player.riddenByEntity == null
                && !player.isPlayerSleeping()
                && player.movementInput != null
                && player.movementInput.getClass() == MovementInputFromOptions.class;
        }

        private static Controls capture(EntityClientPlayerMP player) {
            if (!standard(player)) return null;
            var input = player.movementInput;
            if (!Float.isFinite(input.moveForward) || !Float.isFinite(input.moveStrafe)) return null;
            return new Controls(
                input.moveForward,
                input.moveStrafe,
                input.jump,
                input.sneak,
                player.isSprinting() ? player.sprintingTicksLeft : 0);
        }

        private boolean restore(EntityClientPlayerMP player) {
            if (!standard(player)) return false;
            var input = player.movementInput;
            if (input.moveForward != 0 || input.moveStrafe != 0 || input.jump || input.sneak) return false;
            input.moveForward = forward;
            input.moveStrafe = strafe;
            input.jump = jump;
            input.sneak = sneak;
            if (sprintTicks > 0 && !player.isSprinting() && player.sprintingTicksLeft == 0) {
                player.setSprinting(true);
                player.sprintingTicksLeft = sprintTicks;
            }
            return true;
        }
    }

    private final EntityClientPlayerMP source;
    private final int destination;
    private final GuiScreen screen;
    private final Hud hud;
    private final Controls controls;
    private final boolean inventory;
    private final ItemStack cursor;
    private final CreativeView creativeView;

    private PortalTravelGui(EntityClientPlayerMP source, GuiScreen screen, int destination) {
        this.source = source;
        this.destination = destination;
        this.screen = screen;
        // loadWorld calls preparePlayerToSpawn on the departing player before S07 replaces it.
        hud = new Hud(source);
        controls = screen == null ? Controls.capture(source) : null;
        inventory = source.inventoryContainer instanceof ContainerPlayer && source.inventoryContainer.windowId == 0
            && (source.openContainer == source.inventoryContainer || creativeInventory(source, screen));
        cursor = inventory ? ItemStack.copyItemStack(source.inventory.getItemStack()) : null;
        creativeView = inventory && screen instanceof CreativeState state && creativeInventory(source, screen)
            ? state.ipclassic$captureView()
            : null;
    }

    private static boolean creativeInventory(EntityPlayer player, GuiScreen screen) {
        return screen != null && screen.getClass() == GuiContainerCreative.class
            && player.openContainer == ((GuiContainerCreative) screen).inventorySlots
            && player.openContainer.windowId == 0;
    }

    private boolean persistentScreen(EntityClientPlayerMP player) {
        if (screen == null || screen instanceof EditorScreen || screen instanceof TunerHudScreen) return true;
        if (screen instanceof GuiChat) return !(screen instanceof GuiSleepMP);
        if (screen instanceof PersistentScreen page && !(screen instanceof GuiContainer))
            return page.ipclassic$keepScreen(player);
        var type = screen.getClass();
        return type == GuiIngameMenu.class || type == GuiOptions.class
            || type == GuiControls.class
            || type == GuiVideoSettings.class
            || type == GuiScreenOptionsSounds.class
            || type == GuiLanguage.class
            || type == ScreenChatOptions.class
            || type == GuiScreenResourcePacks.class
            || type == GuiSnooper.class
            || type == GuiShareToLan.class;
    }

    public static boolean transferringInventory(EntityPlayer player) {
        var client = Minecraft.getMinecraft();
        return player == client.thePlayer && client.getNetHandler() instanceof TravelMessage.Receiver receiver
            && receiver.ipclassic$seamlessRespawn();
    }

    public static boolean carrying(EntityPlayer player, Container menu) {
        var client = Minecraft.getMinecraft();
        if (player == null || player != client.thePlayer
            || menu != player.openContainer
            || menu == null
            || menu == player.inventoryContainer
            || menu.windowId <= 0
            || !(client.getNetHandler() instanceof TravelMessage.Receiver receiver)) return false;
        var message = receiver.ipclassic$portalRespawn();
        return message != null && message.seamless() && message.window() == menu.windowId;
    }

    public static boolean transferringInventory(EntityPlayer player, Container menu) {
        if (!(player.inventoryContainer instanceof ContainerPlayer) || player.inventoryContainer.windowId != 0
            || menu != player.inventoryContainer && menu != player.openContainer
            || !transferringInventory(player)) return false;
        return player.openContainer == player.inventoryContainer
            || creativeInventory(player, Minecraft.getMinecraft().currentScreen);
    }

    /**
     * Resolve the snapshot type on approach without sampling the player's HUD before the actual handoff.
     */
    public static Class<?> snapshotType(boolean controls) {
        return controls ? Controls.class : Hud.class;
    }

    public static PortalTravelGui capture(Minecraft client, TravelMessage message) {
        var player = client.thePlayer;
        if (message == null || !message.seamless()
            || message.source() == message.destination()
            || player == null
            || player.dimension != message.source()
            || !player.isEntityAlive()
            || player.deathTime != 0
            || client.theWorld == null
            || client.theWorld.provider.dimensionId != message.source()
            || player.worldObj != client.theWorld) return null;
        return new PortalTravelGui(player, client.currentScreen, message.destination());
    }

    public boolean matches(Minecraft client) {
        var player = client.thePlayer;
        return player != null && client.theWorld != null
            && player.worldObj == client.theWorld
            && player.dimension == destination
            && client.theWorld.provider.dimensionId == destination
            && player.isEntityAlive()
            && player.deathTime == 0
            && player.sendQueue == source.sendQueue
            && player.getEntityId() == source.getEntityId()
            && player.getUniqueID()
                .equals(source.getUniqueID());
    }

    /**
     * Restore untouched animations independently of input. Calling swingItem would send another C0A.
     */
    private void restoreAnimation(EntityClientPlayerMP player) {
        if (player.distanceWalkedModified == 0 && player.prevDistanceWalkedModified == 0) {
            player.distanceWalkedModified = source.distanceWalkedModified;
            player.prevDistanceWalkedModified = source.prevDistanceWalkedModified;
        }
        if (player.cameraYaw == 0 && player.prevCameraYaw == 0
            && player.cameraPitch == 0
            && player.prevCameraPitch == 0) {
            player.cameraYaw = source.cameraYaw;
            player.prevCameraYaw = source.prevCameraYaw;
            player.cameraPitch = source.cameraPitch;
            player.prevCameraPitch = source.prevCameraPitch;
        }
        if (player.limbSwing == 0 && player.limbSwingAmount == 0 && player.prevLimbSwingAmount == 0) {
            player.limbSwing = source.limbSwing;
            player.limbSwingAmount = source.limbSwingAmount;
            player.prevLimbSwingAmount = source.prevLimbSwingAmount;
        }
        if (!player.isSwingInProgress && player.swingProgressInt == 0
            && player.swingProgress == 0
            && player.prevSwingProgress == 0) {
            player.isSwingInProgress = source.isSwingInProgress;
            player.swingProgressInt = source.swingProgressInt;
            player.swingProgress = source.swingProgress;
            player.prevSwingProgress = source.prevSwingProgress;
        }
        if (player.hurtTime == 0 && source.hurtTime > 0 && source.maxHurtTime > 0) {
            player.hurtTime = source.hurtTime;
            player.maxHurtTime = source.maxHurtTime;
            player.attackedAtYaw = source.attackedAtYaw;
        }
    }

    public boolean restore(Minecraft client) {
        if (!matches(client)) return false;
        var player = client.thePlayer;
        if (player == source && carrying(player, player.openContainer)) {
            hud.restore(player);
            return true;
        }
        if (player != source) {
            hud.restore(player);
            restoreAnimation(player);
            boolean restored = controls != null && client.currentScreen == null && controls.restore(player);
            if (player instanceof MovementHistory history) history.ipclassic$carryMovementHistory(source, restored);
            if (inventory && screen instanceof CreativeState state && creativeInventory(source, screen))
                state.ipclassic$detach(source.inventoryContainer);
        }
        boolean localInventory = inventory && player.openContainer == player.inventoryContainer
            && player.inventoryContainer instanceof ContainerPlayer
            && player.inventoryContainer.windowId == 0;
        if (player != source && localInventory
            && player.inventory.mainInventory.length == source.inventory.mainInventory.length
            && player.inventory.armorInventory.length == source.inventory.armorInventory.length) {
            player.inventory.copyInventory(source.inventory);
            if (player instanceof ActiveUse active) active.ipclassic$carryUse(source);
        }
        // A screen opened by a destination listener belongs to the new world.
        if (client.currentScreen != screen) return true;
        if (!localInventory) return false;
        if (persistentScreen(player)) {
            if (player != source && cursor != null && player.inventory.getItemStack() == null)
                player.inventory.setItemStack(cursor);
            return true;
        }
        if (player == source) return false;
        var next = replacement(player, client.playerController.isInCreativeMode());
        return next != null && reopen(client, player, next);
    }

    private GuiContainer replacement(EntityClientPlayerMP player, boolean creative) {
        if (creative && creativeInventory(source, screen)) {
            // Prime the local cache before CreativeCrafting starts treating changes as user edits.
            player.inventoryContainer.detectAndSendChanges();
            return new GuiContainerCreative(player);
        }
        if (!creative && screen.getClass() == GuiInventory.class
            && ((GuiInventory) screen).inventorySlots == source.inventoryContainer
            && source.inventoryContainer instanceof ContainerPlayer from
            && player.inventoryContainer instanceof ContainerPlayer to) {
            if (from.craftMatrix.getSizeInventory() != 4 || to.craftMatrix.getSizeInventory() != 4) return null;
            /*
             * Closing the old GUI drops stacks left in its client-side crafting grid.
             */
            for (int i = 0; i < from.craftMatrix.getSizeInventory(); i++) {
                var stack = from.craftMatrix.getStackInSlotOnClosing(i);
                if (stack != null && to.craftMatrix.getStackInSlot(i) == null)
                    to.craftMatrix.setInventorySlotContents(i, stack);
            }
            return new GuiInventory(player);
        }
        return null;
    }

    private boolean reopen(Minecraft client, EntityClientPlayerMP player, GuiContainer next) {
        var creativeState = creativeView != null && next instanceof CreativeState state ? state : null;
        if (creativeState != null) creativeState.ipclassic$prepareView(creativeView);
        try {
            client.displayGuiScreen(next);
            if (client.currentScreen == next && player.openContainer == next.inventorySlots && creativeState != null)
                creativeState.ipclassic$restoreView(creativeView);
        } finally {
            if (creativeState != null) creativeState.ipclassic$prepareView(null);
        }
        if (client.currentScreen != next) {
            // GuiContainerCreative assigns the container in its constructor, even if a GUI listener cancels.
            if (player.openContainer == next.inventorySlots
                && !(client.currentScreen instanceof GuiContainer replacement
                    && replacement.inventorySlots == next.inventorySlots))
                player.openContainer = player.inventoryContainer;
            return client.currentScreen != screen;
        }
        // The close callback also clears the cursor on the current player.
        if (player.openContainer != next.inventorySlots) return true;
        if (player.inventory.getItemStack() == null) player.inventory.setItemStack(cursor);
        return true;
    }
}
