package dev.immersiveportals.classic.compat;

import java.util.ArrayList;

import net.minecraft.block.Block;
import net.minecraft.entity.Entity;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.item.ItemStack;
import net.minecraft.util.MovingObjectPosition;
import net.minecraft.util.StatCollector;
import net.minecraftforge.common.config.Configuration;

import cpw.mods.fml.common.registry.GameData;
import cpw.mods.fml.relauncher.Side;
import cpw.mods.fml.relauncher.SideOnly;
import dev.immersiveportals.classic.ImmersivePortals;
import dev.immersiveportals.classic.api.client.PortalTargets;
import dev.immersiveportals.classic.client.PortalInspection;
import dev.immersiveportals.classic.client.PortalTargeting;
import dev.immersiveportals.classic.client.PortalTargeting.TargetView;
import dev.immersiveportals.classic.portal.PortalRay;
import mcp.mobius.waila.api.SpecialChars;
import mcp.mobius.waila.api.impl.ConfigHandler;
import mcp.mobius.waila.api.impl.DataAccessorCommon;
import mcp.mobius.waila.handlers.HUDHandlerBlocks;
import mcp.mobius.waila.handlers.HUDHandlerEntities;
import mcp.mobius.waila.overlay.Tooltip;
import mcp.mobius.waila.utils.Constants;

@SideOnly(Side.CLIENT)
public class PortalWaila {

    private static final HUDHandlerBlocks BLOCKS = new HUDHandlerBlocks();
    private static final HUDHandlerEntities ENTITIES = new HUDHandlerEntities();
    private static DataAccessorCommon remote;
    private static TargetView destination;
    private static Object component;
    private static boolean tracedLiquids;
    private static Tooltip tooltip;
    private static long nextWarning;

    private PortalWaila() {}

    public static void clear() {
        remote = null;
        destination = null;
        component = null;
        tooltip = null;
    }

    public static boolean remote(MovingObjectPosition hit) {
        return remote != null && remote.mop == hit;
    }

    public static boolean hidden(Entity entity) {
        return entity instanceof EntityPlayer player && player.isInvisible()
            && !ConfigHandler.instance()
                .getConfig("vanilla.show_invisible_players");
    }

    public static Entity entity() {
        return remote == null ? null : remote.entity;
    }

    public static ItemStack stack() {
        var stack = remote == null ? null : remote.stack;
        return stack == null || stack.getItem() == null ? null
            : new ItemStack(stack.getItem(), 1, stack.getItemDamage());
    }

    public static boolean current() {
        if (destination == null) return false;
        var view = PortalTargeting.inspect(tracedLiquids);
        if (!matches(view)) return false;
        if (view != destination && remote != null) {
            /*
             * Waila ticks more slowly than the crosshair.
             */
            var hit = PortalInspection.copyHit(view.hit());
            remote.mop.hitVec = hit.hitVec;
            remote.mop.hitInfo = hit.hitInfo;
            destination = view;
        }
        return true;
    }

    private static boolean matches(TargetView view) {
        if (destination == null) return false;
        if (view == destination) return remote != null && (remote.tileEntity == null || !remote.tileEntity.isInvalid());
        if (view == null || view.ray() == null
            || !view.ray()
                .samePath(destination.ray()))
            return false;
        var now = view.hit();
        var old = destination.hit();
        if (now.entityHit != null || old.entityHit != null)
            return now.entityHit == old.entityHit && !now.entityHit.isDead && !hidden(now.entityHit);
        return view.blocks() == destination.blocks() && now.blockX == old.blockX
            && now.blockY == old.blockY
            && now.blockZ == old.blockZ
            && now.sideHit == old.sideHit
            && PortalRay.part(now) == PortalRay.part(old)
            && currentPart(view);
    }

    private static boolean currentPart(TargetView view) {
        if (remote == null || remote.tileEntity == null) return component == null;
        var hit = view.hit();
        try {
            var tile = view.blocks()
                .getTileEntity(hit.blockX, hit.blockY, hit.blockZ);
            if (tile != remote.tileEntity || tile.isInvalid()) return false;
            var selected = WailaParts.select(tile, hit);
            return (selected == null ? null : selected.part()) == component;
        } catch (RuntimeException | LinkageError failure) {
            warn(failure);
            return false;
        }
    }

    public static void decorate(TargetView view) {
        if (remote instanceof WailaSnapshot snapshot && matches(view)) snapshot.decorate(view);
    }

    public static Tooltip tooltip() {
        return tooltip;
    }

    public static MovingObjectPosition trace() {
        boolean liquids = tracedLiquids;
        try {
            var config = ConfigHandler.instance();
            liquids = config.getConfig(Configuration.CATEGORY_GENERAL, Constants.CFG_WAILA_LIQUID, true);
            var view = PortalTargeting.inspect(liquids);
            if (view == null || view.ray() == null || view.hit().entityHit != null) PortalInspection.dismiss(liquids);
            if (view == null) return null;
            var hit = view.hit();
            if (hidden(hit.entityHit)) return null;
            if (view.ray() == null) return hit;
            destination = view;
            tracedLiquids = liquids;
            var context = PortalTargeting.context(view);
            if (context == null) return null;
            var result = PortalTargets.invoke(context, () -> build(view, tracedLiquids));
            var selected = WailaParts.select(remote.tileEntity, hit);
            component = selected == null ? null : selected.part();
            return result;
        } catch (RuntimeException | LinkageError error) {
            clear();
            PortalInspection.dismiss(liquids);
            warn(error);
            return null;
        }
    }

    private static MovingObjectPosition build(TargetView view, boolean liquids) {
        var config = ConfigHandler.instance();
        var hit = view.hit();
        var player = PortalTargets.viewer();
        String route = SpecialChars.AQUA + StatCollector.translateToLocalFormatted(
            "ipclassic.waila.dimension",
            view.ray()
                .dimension());
        try {
            var snapshot = new WailaSnapshot(player.worldObj, view, liquids);
            tooltip = snapshot.tooltip(route);
            remote = snapshot;
            return snapshot.mop;
        } catch (RuntimeException | LinkageError failure) {
            warn(failure);
        }
        var data = new DataAccessorCommon();
        data.player = player;
        data.world = player.worldObj;
        data.mop = PortalInspection.copyHit(hit);
        var lines = new ArrayList<String>();
        if (hit.entityHit != null) {
            data.entity = hit.entityHit;
            ENTITIES.getWailaHead(data.entity, lines, data, config);
            ENTITIES.getWailaBody(data.entity, lines, data, config);
            lines.add(route);
            ENTITIES.getWailaTail(data.entity, lines, data, config);
            tooltip = new Tooltip(lines, data.entity);
        } else {
            int x = hit.blockX, y = hit.blockY, z = hit.blockZ;
            data.block = view.blocks()
                .getBlock(x, y, z);
            data.metadata = view.blocks()
                .getBlockMetadata(x, y, z);
            data.blockID = Block.getIdFromBlock(data.block);
            data.blockResource = GameData.getBlockRegistry()
                .getNameForObject(data.block);
            data.stack = new ItemStack(data.block, 1, data.metadata);
            boolean tile = data.block.hasTileEntity(data.metadata);
            if (tile) data.stack = PortalInspection.display(view, liquids, data.stack);
            else PortalInspection.dismiss(liquids);
            var status = tile ? PortalInspection.status() : null;
            boolean icon = data.stack.getItem() != null;
            if (icon) PortalTooltip.overlay(() -> BLOCKS.getWailaHead(data.stack, lines, data, config));
            else lines.add(data.block.getLocalizedName());
            if (tile && (data.player.isSneaking()
                || !config.getConfig(Configuration.CATEGORY_GENERAL, Constants.CFG_WAILA_SHIFTBLOCK, false))) {
                PortalInspection.gauges(lines, status);
            }
            lines.add(route);
            if (icon) BLOCKS.getWailaTail(data.stack, lines, data, config);
            tooltip = icon ? new Tooltip(lines, data.stack) : new Tooltip(lines, false);
        }
        remote = data;
        return data.mop;
    }

    public static void warn(Throwable failure) {
        long now = System.nanoTime();
        if (nextWarning == 0 || now - nextWarning >= 0) {
            nextWarning = now + 10_000_000_000L;
            ImmersivePortals.LOG.warn("Unable to inspect portal target with Waila", failure);
        }
    }
}
