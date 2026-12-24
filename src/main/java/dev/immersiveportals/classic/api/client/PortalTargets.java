package dev.immersiveportals.classic.api.client;

import java.util.function.Supplier;

import net.minecraft.client.Minecraft;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.item.ItemStack;
import net.minecraft.util.ChunkCoordinates;
import net.minecraft.util.IChatComponent;
import net.minecraft.util.MathHelper;

import cpw.mods.fml.relauncher.Side;
import cpw.mods.fml.relauncher.SideOnly;
import dev.immersiveportals.classic.api.PortalContext;
import dev.immersiveportals.classic.client.PortalTargeting;

@SideOnly(Side.CLIENT)
public class PortalTargets {

    private static PortalTargets active;
    private static Viewer cached;

    private final PortalContext context;
    private final Thread owner = Thread.currentThread();
    private Viewer viewer;

    private PortalTargets(PortalContext context) {
        this.context = context;
    }

    public static PortalContext current(EntityPlayer player) {
        var scope = active;
        return scope != null && scope.owner == Thread.currentThread()
            && player != null
            && (player == scope.context.player() || player == scope.viewer) ? scope.context : null;
    }

    public static PortalContext target(boolean liquids) {
        var client = Minecraft.getMinecraft();
        if (client == null || !client.func_152345_ab()) return null;
        var context = current(client.thePlayer);
        return context != null ? context : PortalTargeting.context(PortalTargeting.inspect(liquids));
    }

    /*
     * Only the hit changes during a synchronous UI callback. Never replay a click from this scope.
     */
    public static <T> T invoke(PortalContext context, Supplier<T> action) {
        var client = Minecraft.getMinecraft();
        if (client == null || !client.func_152345_ab()
            || client.thePlayer != context.player()
            || client.theWorld != context.source()) throw new IllegalStateException("Inactive client portal target");
        var previous = active;
        var priorHit = client.objectMouseOver;
        var priorEntity = client.pointedEntity;
        var hit = context.hit();
        var scope = new PortalTargets(context);
        active = scope;
        try {
            client.objectMouseOver = hit;
            client.pointedEntity = hit.entityHit;
            return action.get();
        } finally {
            if (active == scope) {
                active = previous;
                if (client.theWorld == context.source() && client.thePlayer == context.player()) {
                    client.objectMouseOver = priorHit;
                    client.pointedEntity = priorEntity;
                    if (scope.viewer != null) cached = scope.viewer;
                }
            }
        }
    }

    /*
     * Display players never join the world or own a network connection or menu.
     */
    public static EntityPlayer viewer() {
        var scope = active;
        if (scope == null || scope.owner != Thread.currentThread()) return null;
        if (scope.viewer == null) {
            var context = scope.context;
            var player = context.player();
            if (cached == null || cached.worldObj != context.world()
                || cached.getGameProfile() != player.getGameProfile()
                || cached.isDead) cached = new Viewer(context);
            scope.viewer = cached;
            cached = null;
            scope.viewer.update(context);
        }
        return scope.viewer;
    }

    public static void clear() {
        if (active != null && active.owner == Thread.currentThread()) {
            var client = Minecraft.getMinecraft();
            if (client.thePlayer == active.context.player()) {
                client.objectMouseOver = null;
                client.pointedEntity = null;
            }
        }
        active = null;
        cached = null;
    }

    private static class Viewer extends EntityPlayer {

        private Viewer(PortalContext context) {
            super(
                context.world(),
                context.player()
                    .getGameProfile());
        }

        private void update(PortalContext context) {
            var player = context.player();
            var eye = context.eye();
            eyeHeight = getDefaultEyeHeight();
            setPosition(eye.x(), eye.y(), eye.z());
            lastTickPosX = prevPosX = posX;
            lastTickPosY = prevPosY = posY;
            lastTickPosZ = prevPosZ = posZ;
            rotationYaw = prevRotationYaw = rotationYawHead = prevRotationYawHead = context.yaw();
            renderYawOffset = prevRenderYawOffset = rotationYaw;
            rotationPitch = prevRotationPitch = context.pitch();
            ticksExisted = player.ticksExisted;
            onGround = player.onGround;
            setSneaking(player.isSneaking());
            capabilities.isCreativeMode = player.capabilities.isCreativeMode;
            capabilities.allowEdit = player.capabilities.allowEdit;
            capabilities.isFlying = player.capabilities.isFlying;
            capabilities.allowFlying = player.capabilities.allowFlying;
            if (inventory.currentItem >= 0 && inventory.currentItem < inventory.mainInventory.length)
                inventory.mainInventory[inventory.currentItem] = null;
            inventory.currentItem = player.inventory.currentItem;
            if (inventory.currentItem >= 0 && inventory.currentItem < inventory.mainInventory.length)
                inventory.mainInventory[inventory.currentItem] = ItemStack.copyItemStack(player.getHeldItem());
        }

        @Override
        public void addChatMessage(IChatComponent message) {}

        @Override
        public boolean canCommandSenderUseCommand(int level, String command) {
            return false;
        }

        @Override
        public ChunkCoordinates getPlayerCoordinates() {
            return new ChunkCoordinates(
                MathHelper.floor_double(posX),
                MathHelper.floor_double(posY),
                MathHelper.floor_double(posZ));
        }
    }
}
