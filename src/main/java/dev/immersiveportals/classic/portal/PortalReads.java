package dev.immersiveportals.classic.portal;

import net.minecraft.block.Block;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.inventory.GuiContainer;
import net.minecraft.entity.Entity;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.inventory.Container;
import net.minecraft.inventory.Slot;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.ChunkCoordinates;
import net.minecraft.util.MathHelper;
import net.minecraft.util.MovingObjectPosition;
import net.minecraft.util.Vec3;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;

import cpw.mods.fml.relauncher.Side;
import cpw.mods.fml.relauncher.SideOnly;
import dev.immersiveportals.classic.api.PortalContext;
import dev.immersiveportals.classic.api.PortalStructure.Cell;
import dev.immersiveportals.classic.client.PortalTileView;
import dev.immersiveportals.classic.core.math.LookAngles;
import dev.immersiveportals.classic.core.math.Vec3D;
import dev.immersiveportals.classic.server.PortalContainerSession;
import dev.immersiveportals.classic.server.PortalInteraction;
import dev.immersiveportals.classic.server.PortalMining;
import dev.immersiveportals.classic.server.PortalTileMenus;

public class PortalReads {

    private PortalReads() {}

    public static PortalContext at(Entity actor, World world, int x, int y, int z) {
        if (!(actor instanceof EntityPlayer player)) return null;
        var context = PortalContext.current(player);
        if (context == null || context.player() != actor || context.world() != world) return null;
        if (context.atBlock(x, y, z)) return context;
        return !world.isRemote && PortalInteraction.placingAt(player, world, x, y, z) ? context : null;
    }

    public static PortalContext at(Entity actor, Object target) {
        if (!(actor instanceof EntityPlayer player)) return null;
        var context = PortalContext.current(player);
        if (context == null || context.player() != actor) return null;
        if (target instanceof Entity entity) return context.atEntity(entity) ? context : null;
        if (target instanceof TileEntity tile)
            return context.tile() == tile && tile.getWorldObj() == context.world() && !tile.isInvalid() ? context
                : null;
        if (!(target instanceof Container menu) || menu == player.inventoryContainer) return null;
        boolean active = player instanceof EntityPlayerMP server ? PortalContainerSession.projecting(server, menu)
            : PortalMenuView.projecting(player, menu);
        return active ? context : null;
    }

    public static PortalContext at(Entity actor, Object target, int metadata) {
        return actor instanceof EntityPlayerMP player && target instanceof Block block
            && PortalMining.checking(player, block, metadata) ? PortalContext.current(player) : null;
    }

    public static PortalContext access(Object actor, Object receiver) {
        return actor instanceof EntityPlayer player ? at(player, receiver) : null;
    }

    public static World menuWorld(World original, EntityPlayer player, Object tile) {
        var context = factory(player);
        return context != null && tile == context.tile() ? world(original, context) : original;
    }

    public static World menuWorld(World original, EntityPlayer player, int x, int y, int z) {
        var context = factory(player);
        return context != null && context.atBlock(x, y, z) ? world(original, context) : original;
    }

    private static PortalContext factory(EntityPlayer player) {
        if (player.worldObj.isRemote ? !constructing() : PortalTileMenus.opening() == null) return null;
        var context = PortalContext.current(player);
        return context != null && context.player() == player
            && context.tile() != null
            && !context.tile()
                .isInvalid() ? context : null;
    }

    @SideOnly(Side.CLIENT)
    private static boolean constructing() {
        return PortalTileView.constructing();
    }

    @SideOnly(Side.CLIENT)
    private static boolean screen(Object receiver, Container menu) {
        return receiver instanceof GuiContainer gui && gui.inventorySlots == menu
            && Minecraft.getMinecraft().currentScreen == gui;
    }

    /**
     * Bind retained player fields to the exact live window and slot.
     */
    public static PortalContext menu(Object actor, Object receiver) {
        if (!(actor instanceof EntityPlayer player)) return null;
        var menu = player.openContainer;
        if (menu == null || menu == player.inventoryContainer) return null;
        boolean active = player instanceof EntityPlayerMP server ? PortalContainerSession.acting(server)
            : PortalMenuView.projecting(player, menu);
        if (!active) return null;
        if (receiver != menu && !(player.worldObj.isRemote && screen(receiver, menu))) {
            if (!(receiver instanceof Slot slot) || slot.inventory == player.inventory) return null;
            int index = slot.slotNumber;
            if (index < 0 || index >= menu.inventorySlots.size() || menu.inventorySlots.get(index) != slot) return null;
        }
        return PortalContext.current(player);
    }

    public static PortalContext placed(Entity actor, Object target) {
        if (!(actor instanceof EntityPlayerMP player) || !(target instanceof TileEntity tile)
            || tile.isInvalid()
            || !(tile.getWorldObj() instanceof WorldServer world)
            || !PortalInteraction.placing(player, world)) return null;
        var context = at(actor, world, tile.xCoord, tile.yCoord, tile.zCoord);
        return context != null && new Cell(world, tile.xCoord, tile.yCoord, tile.zCoord).tile() == tile ? context
            : null;
    }

    public static PortalContext at(Entity actor, World world, ItemStack stack, Object item) {
        return actor instanceof EntityPlayerMP player && stack != null
            && stack.getItem() == item
            && PortalInteraction.using(player, world, stack) ? PortalContext.current(player) : null;
    }

    public static PortalContext at(Entity actor, Entity entity, ItemStack stack, Object item) {
        return actor instanceof EntityPlayerMP player && item instanceof Item owner
            && PortalInteraction.using(player, entity, stack, owner) ? PortalContext.current(player) : null;
    }

    public static MovingObjectPosition retrace(Block block, World world, int x, int y, int z, Vec3 start, Vec3 end,
        EntityPlayer player) {
        var context = PortalContext.current(player);
        if (context == null || context.world() != world || !context.atBlock(x, y, z))
            return block.collisionRayTrace(world, x, y, z, start, end);
        var tile = world instanceof WorldServer server ? new Cell(server, x, y, z).tile()
            : world.getTileEntity(x, y, z);
        if (tile != context.tile() || world.getBlock(x, y, z) != block) return null;
        var hit = context.hit();
        if (player instanceof EntityPlayerMP server) {
            if (!PortalInteraction.acceptsTrace(server, context, hit)) return null;
            PortalInteraction.retraced(server, world, hit);
        }
        return hit;
    }

    public static PortalContext tracing(Entity actor) {
        if (!(actor instanceof EntityPlayer player)
            || player instanceof EntityPlayerMP server && !PortalInteraction.tracing(server)) return null;
        return PortalContext.current(player);
    }

    public static PortalContext tracing(Entity actor, World explicit) {
        if (explicit == null) return null;
        var context = tracing(actor);
        return context != null && context.world() == explicit ? context : null;
    }

    public static MovingObjectPosition trace(World world, Vec3 from, Vec3 to, PortalContext context, boolean previous) {
        return selected(world, from, to, context, previous) ? hit(context, from, to, false, false)
            : world.rayTraceBlocks(from, to);
    }

    public static MovingObjectPosition trace(World world, Vec3 from, Vec3 to, boolean liquids, PortalContext context,
        boolean previous) {
        return selected(world, from, to, context, previous) ? hit(context, from, to, liquids, false)
            : world.rayTraceBlocks(from, to, liquids);
    }

    public static MovingObjectPosition trace(World world, Vec3 from, Vec3 to, boolean liquids, boolean solid,
        boolean miss, PortalContext context, boolean previous) {
        return selected(world, from, to, context, previous) ? hit(context, from, to, liquids, solid)
            : world.func_147447_a(from, to, liquids, solid, miss);
    }

    private static boolean selected(World world, Vec3 from, Vec3 to, PortalContext context, boolean previous) {
        if (context == null || world == null
            || world != context.world() && world != context.source()
            || from == null
            || to == null) return false;
        var player = context.player();
        if (player instanceof EntityPlayerMP server && !PortalInteraction.tracing(server)) return false;
        var start = PortalRay.point(from);
        var delta = PortalRay.point(to)
            .sub(start);
        if (!delta.isFinite() || delta.lengthSquared() < 1e-12) return false;
        var direction = delta.normalized();
        if (world == context.world() && start.distanceSquaredTo(context.eye()) < 1e-6
            && direction.distanceSquaredTo(context.look()) < 1e-6) return true;
        var eye = PortalRay.eye(player);
        double dy = start.y() - eye.y();
        if (Math.abs(start.x() - eye.x()) > 1e-4 || Math.abs(start.z() - eye.z()) > 1e-4
            || !(Math.abs(dy) < 1e-4
                || !context.source().isRemote && (Math.abs(dy + player.getDefaultEyeHeight()) < 1e-4
                    || player.isSneaking() && Math.abs(dy + 0.08) < 1e-4)))
            return false;
        return direction.distanceSquaredTo(PortalRay.point(player.getLookVec())) < 1e-6
            || previous && direction.distanceSquaredTo(PortalRay.point(player.getLook(0))) < 1e-6;
    }

    private static MovingObjectPosition hit(PortalContext context, Vec3 from, Vec3 to, boolean liquids, boolean solid) {
        var hit = context.hit();
        if (hit.typeOfHit != MovingObjectPosition.MovingObjectType.BLOCK || hit.hitVec == null
            || context.ray()
                .projectedDistanceSquared(context.player(), PortalRay.point(hit.hitVec))
                > from.squareDistanceTo(to) + 1e-6)
            return null;
        var world = context.world();
        if (context.player() instanceof EntityPlayerMP server) {
            if (!PortalInteraction.acceptsTrace(server, context, hit)) return null;
        } else if (!world.blockExists(hit.blockX, hit.blockY, hit.blockZ)
            || world.getTileEntity(hit.blockX, hit.blockY, hit.blockZ) != context.tile()) return null;
        if (!PortalRay.collidable(world, hit, liquids, solid)) return null;
        if (context.player() instanceof EntityPlayerMP server) PortalInteraction.retraced(server, world, hit);
        return hit;
    }

    public static World placementWorld(EntityPlayer read, World original, EntityPlayer actor,
        MovingObjectPosition hit) {
        return read == actor && actor instanceof EntityPlayerMP server && original == actor.worldObj
            ? PortalInteraction.placementWorld(server, hit, original)
            : original;
    }

    public static World world(World original, PortalContext context) {
        return context == null || original != context.source() ? original : context.world();
    }

    public static WorldServer serverWorld(WorldServer original, PortalContext context) {
        return context != null && original == context.source() && context.world() instanceof WorldServer server ? server
            : original;
    }

    public static int dimension(int original, PortalContext context) {
        return context == null ? original : context.world().provider.dimensionId;
    }

    public static float yaw(float original, PortalContext context) {
        return context == null ? original : context.yaw();
    }

    public static float pitch(float original, PortalContext context) {
        return context == null ? original : context.pitch();
    }

    private static Vec3D previousLook(PortalContext context) {
        var player = context.player();
        return context.transform()
            .applyDirection(LookAngles.direction(player.prevRotationYaw, player.prevRotationPitch));
    }

    public static float previousYaw(float original, PortalContext context) {
        if (context == null) return original;
        double yaw = context.yaw();
        return (float) (yaw + LookAngles.wrapDegrees(LookAngles.yawOf(previousLook(context), yaw) - yaw));
    }

    public static float previousPitch(float original, PortalContext context) {
        return context == null ? original : (float) LookAngles.pitchOf(previousLook(context));
    }

    public static float headYaw(float original, PortalContext context) {
        if (context == null) return original;
        var look = context.transform()
            .applyDirection(LookAngles.direction(original, context.player().rotationPitch));
        return (float) LookAngles.yawOf(look, original);
    }

    public static double x(double original, PortalContext context) {
        return context == null ? original
            : context.eye()
                .x();
    }

    public static double y(double original, PortalContext context) {
        return context == null ? original
            : context.position()
                .y();
    }

    public static double z(double original, PortalContext context) {
        return context == null ? original
            : context.eye()
                .z();
    }

    private static Vec3D previous(PortalContext context) {
        var player = context.player();
        var delta = new Vec3D(
            player.prevPosX - player.posX,
            player.prevPosY - player.posY,
            player.prevPosZ - player.posZ);
        return context.position()
            .add(
                context.transform()
                    .applyVector(delta));
    }

    public static double previousX(double original, PortalContext context) {
        return context == null ? original : previous(context).x();
    }

    public static double previousY(double original, PortalContext context) {
        return context == null ? original : previous(context).y();
    }

    public static double previousZ(double original, PortalContext context) {
        return context == null ? original : previous(context).z();
    }

    public static Vec3 eye(Vec3 original, PortalContext context) {
        return context == null || original == null ? original : PortalRay.vector(context.eye());
    }

    public static Vec3 interpolatedEye(Vec3 original, PortalContext context) {
        if (original == null || context == null) return original;
        var delta = PortalRay.point(original)
            .sub(PortalRay.eye(context.player()));
        return PortalRay.vector(
            context.eye()
                .add(
                    context.transform()
                        .applyVector(delta)));
    }

    public static Vec3 interpolatedLook(Vec3 original, PortalContext context) {
        if (original == null || context == null) return original;
        return PortalRay.vector(
            context.transform()
                .applyDirection(PortalRay.point(original)));
    }

    public static ChunkCoordinates coordinates(ChunkCoordinates original, PortalContext context) {
        if (context == null || original == null) return original;
        var position = context.position();
        double offset = context.source().isRemote ? 0.5 : 0;
        return new ChunkCoordinates(
            MathHelper.floor_double(position.x() + offset),
            MathHelper.floor_double(position.y() + 0.5),
            MathHelper.floor_double(position.z() + offset));
    }

    public static Vec3 look(Vec3 original, PortalContext context) {
        return context == null || original == null ? original : PortalRay.vector(context.look());
    }
}
