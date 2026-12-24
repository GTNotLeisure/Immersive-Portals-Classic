package dev.immersiveportals.classic.compat;

import java.awt.Point;
import java.util.ArrayList;
import java.util.List;

import net.minecraft.block.Block;
import net.minecraft.client.Minecraft;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.item.ItemStack;
import net.minecraft.util.MovingObjectPosition;
import net.minecraft.util.StatCollector;
import net.minecraft.world.World;

import codechicken.nei.HUDRenderer;
import codechicken.nei.api.ItemInfo;
import codechicken.nei.recipe.StackInfo;
import cpw.mods.fml.common.Optional;
import cpw.mods.fml.relauncher.Side;
import cpw.mods.fml.relauncher.SideOnly;
import dev.immersiveportals.classic.ImmersivePortals;
import dev.immersiveportals.classic.api.client.PortalTargets;
import dev.immersiveportals.classic.client.PortalInspection;
import dev.immersiveportals.classic.client.PortalTargeting;
import dev.immersiveportals.classic.client.PortalTargeting.TargetView;
import dev.immersiveportals.classic.portal.PortalRay;

@SideOnly(Side.CLIENT)
public class PortalNei {

    private static long nextWarning;

    private PortalNei() {}

    @Optional.Method(modid = Mods.Id.NEI)
    public static void draw(Point position) {
        var mc = Minecraft.getMinecraft();
        boolean liquids = PortalRay.picksLiquid(mc.thePlayer) && !mc.gameSettings.keyBindAttack.getIsKeyPressed();
        try {
            var view = PortalTargeting.inspect(liquids);
            var context = PortalTargeting.context(view);
            if (context == null || view.hit().entityHit != null) {
                PortalInspection.dismiss(liquids);
                return;
            }
            PortalTargets.invoke(context, () -> {
                draw(position, view, liquids, PortalTargets.viewer());
                return null;
            });
        } catch (RuntimeException | LinkageError failure) {
            warn(failure);
        }
    }

    @Optional.Method(modid = Mods.Id.NEI)
    private static void draw(Point position, TargetView view, boolean liquids, EntityPlayer player) {
        var world = player.worldObj;
        var hit = view.hit();
        int x = hit.blockX, y = hit.blockY, z = hit.blockZ;
        var block = world.getBlock(x, y, z);
        int meta = world.getBlockMetadata(x, y, z);
        boolean tile = block.hasTileEntity(meta);
        if (!tile) PortalInspection.dismiss(liquids);
        var stack = tile ? PortalInspection.display(view, liquids, null) : null;
        var status = tile ? PortalInspection.status() : null;
        if (stack == null) stack = identify(block, world, player, hit, tile);
        if (stack == null) stack = new ItemStack(block, 1, meta);
        var lines = new ArrayList<String>();
        if (stack.getItem() != null) {
            try {
                var display = stack.copy();
                lines.addAll(PortalTooltip.overlay(() -> text(display, world, player, hit)));
            } catch (RuntimeException | LinkageError failure) {
                warn(failure);
            }
        }
        if (lines.isEmpty()) lines.add(block.getLocalizedName());
        PortalInspection.gauges(lines, status);
        lines.add(
            StatCollector.translateToLocalFormatted(
                "ipclassic.waila.dimension",
                view.ray()
                    .dimension()));
        HUDRenderer.renderOverlay(stack, lines, position);
    }

    @Optional.Method(modid = Mods.Id.NEI)
    private static List<String> text(ItemStack item, World world, EntityPlayer player, MovingObjectPosition hit) {
        return ItemInfo.getText(item, world, player, PortalInspection.copyHit(hit));
    }

    /*
     * Keep NEI's registered identifiers and ranking, without the generic shearing and drop callbacks.
     */
    @Optional.Method(modid = Mods.Id.NEI)
    private static ItemStack identify(Block block, World world, EntityPlayer player, MovingObjectPosition hit,
        boolean tile) {
        try {
            var identifiers = ItemInfo.highlightIdentifiers;
            if (identifiers.containsKey(null) || identifiers.containsKey(block)) {
                var items = new ArrayList<ItemStack>();
                for (int pass = 0; pass < 2; pass++) {
                    for (var provider : identifiers.get(pass == 0 ? null : block)) {
                        try {
                            var item = provider.identifyHighlight(world, player, PortalInspection.copyHit(hit));
                            if (item != null && item.getItem() != null)
                                items.add(new ItemStack(item.getItem(), 1, item.getItemDamage()));
                        } catch (RuntimeException | LinkageError failure) {
                            warn(failure);
                        }
                    }
                }
                if (items.size() == 1) return items.get(0);
                if (!items.isEmpty()) return StackInfo.getItemStackWithMinimumDamage(items.toArray(ItemStack[]::new));
            }
            if (!tile) {
                var pick = block
                    .getPickBlock(PortalInspection.copyHit(hit), world, hit.blockX, hit.blockY, hit.blockZ, player);
                if (pick != null && pick.getItem() != null)
                    return new ItemStack(pick.getItem(), 1, pick.getItemDamage());
            }
        } catch (RuntimeException | LinkageError failure) {
            warn(failure);
        }
        return null;
    }

    private static void warn(Throwable failure) {
        long now = System.nanoTime();
        if (nextWarning == 0 || now - nextWarning >= 0) {
            nextWarning = now + 10_000_000_000L;
            ImmersivePortals.LOG.warn("Unable to inspect portal target with NEI", failure);
        }
    }
}
