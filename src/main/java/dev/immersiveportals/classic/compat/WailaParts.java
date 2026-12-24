package dev.immersiveportals.classic.compat;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.MovingObjectPosition;
import net.minecraftforge.common.util.Constants.NBT;

import appeng.api.config.SecurityPermissions;
import appeng.api.networking.IGridNode;
import appeng.api.networking.security.ISecurityGrid;
import appeng.api.parts.IPart;
import appeng.api.parts.IPartHost;
import appeng.api.parts.PartItemStack;
import appeng.integration.modules.waila.PartWailaDataProvider;
import appeng.integration.modules.waila.part.P2PStateWailaDataProvider;
import appeng.parts.automation.PartSharedItemBus;
import appeng.parts.networking.IUsedChannelProvider;
import appeng.parts.p2p.PartP2PTunnel;
import appeng.util.Platform;
import cpw.mods.fml.common.Optional;
import dev.immersiveportals.classic.ImmersivePortals;
import dev.immersiveportals.classic.api.PortalContext;
import dev.immersiveportals.classic.api.PortalStructure.Cell;
import dev.immersiveportals.classic.net.InspectReply;
import dev.immersiveportals.classic.net.InspectReply.Key;
import dev.immersiveportals.classic.net.InspectReply.PartStatus;
import dev.immersiveportals.classic.server.PortalInteraction.Target;
import mcp.mobius.waila.api.impl.ModuleRegistrar;

public class WailaParts {

    public record Mount(Object part, int side, boolean inspectable) {}

    private static final Set<Class<?>> WARNED = ConcurrentHashMap.newKeySet();

    private WailaParts() {}

    public static Mount select(TileEntity tile, MovingObjectPosition hit) {
        if (tile == null || tile.isInvalid()
            || hit.hitVec == null
            || tile.xCoord != hit.blockX
            || tile.yCoord != hit.blockY
            || tile.zCoord != hit.blockZ
            || !Mods.aeSupported()
            || !Mods.wailaTargets()) return null;
        try {
            return Ae.select(tile, hit);
        } catch (RuntimeException | LinkageError failure) {
            warn(tile, failure);
            return null;
        }
    }

    public static InspectReply read(Target target, Key key, int request, int mount) {
        var tile = target.tile();
        var selected = select(tile, target.hit());
        if (selected == null || !selected.inspectable() || selected.side() != mount) return null;
        try {
            var context = PortalContext.current(target.player());
            if (context == null || context.world() != target.world()
                || context.tile() != tile
                || !context.atBlock(tile.xCoord, tile.yCoord, tile.zCoord)) return null;
            return Ae.read(target, key, request, selected);
        } catch (RuntimeException | LinkageError failure) {
            warn(tile, failure);
            return null;
        }
    }

    public static NBTTagCompound display(Object provider, TileEntity tile, MovingObjectPosition hit, ItemStack stack,
        PartStatus status) {
        if (tile == null || stack == null || status == null || !Mods.aeSupported() || !Mods.wailaTargets()) return null;
        try {
            return Ae.display(provider, tile, hit, stack, status);
        } catch (RuntimeException | LinkageError failure) {
            warn(tile, failure);
            return null;
        }
    }

    private static void warn(TileEntity tile, Throwable failure) {
        if (WARNED.add(tile.getClass())) {
            ImmersivePortals.LOG.warn(
                "Unable to read a portal part for {}",
                tile.getClass()
                    .getName(),
                failure);
        }
    }

    private static class Ae {

        @Optional.Method(modid = Mods.Id.AE2)
        private static Mount select(TileEntity tile, MovingObjectPosition hit) {
            if (tile instanceof IPartHost host) {
                if (host.getTile() != tile) return null;
            } else if (!Mods.multipart() || !MultipartHits.host(tile)) return null;
            var point = hit.hitVec.addVector(-hit.blockX, -hit.blockY, -hit.blockZ);
            var selected = Platform.selectPartFromTE(tile, point);
            if (selected == null || selected.part == null || selected.side == null) return null;
            var part = selected.part;
            return new Mount(
                part,
                selected.side.ordinal(),
                part instanceof IUsedChannelProvider || part instanceof PartP2PTunnel
                    || part instanceof PartSharedItemBus<?>);
        }

        @Optional.Method(modid = Mods.Id.AE2)
        private static boolean allowed(Target target, IPart part, IGridNode node) {
            var player = target.player();
            if (node == null || node.getMachine() != part
                || node.getWorld() != target.world()
                || !node.isActive()
                || node.getGrid() == null
                || !MeNetworkLinks.owned(player.getUniqueID(), node.getPlayerID())) return false;
            ISecurityGrid security = node.getGrid()
                .getCache(ISecurityGrid.class);
            return security != null && security.hasPermission(player, SecurityPermissions.BUILD);
        }

        @Optional.Method(modid = Mods.Id.AE2)
        private static InspectReply read(Target target, Key key, int request, Mount selected) {
            var tile = target.tile();
            var cell = new Cell(target.world(), tile.xCoord, tile.yCoord, tile.zCoord);
            var part = (IPart) selected.part();
            var node = part.getGridNode();
            if (cell.tile() != tile || !allowed(target, part, node)) return null;
            var grid = node.getGrid();
            var stack = part.getItemStack(PartItemStack.World);
            if (stack == null || stack.getItem() == null) return null;
            var data = sample(target, selected.side());
            if (data == null || !data.valid() || cell.tile() != tile) return null;
            var current = select(tile, target.hit());
            if (current == null || current.part() != part
                || current.side() != selected.side()
                || part.getGridNode() != node
                || node.getGrid() != grid
                || !allowed(target, part, node)) return null;
            return new InspectReply(key, stack, request, data);
        }

        @Optional.Method(modid = Mods.Id.WAILA)
        private static PartStatus sample(Target target, int side) {
            var tile = target.tile();
            for (var group : ModuleRegistrar.instance()
                .getNBTProviders(tile)
                .values()) {
                for (var provider : group) {
                    if (!(provider instanceof PartWailaDataProvider)) continue;
                    var tag = provider.getNBTData(
                        target.player(),
                        tile,
                        new NBTTagCompound(),
                        target.world(),
                        tile.xCoord,
                        tile.yCoord,
                        tile.zCoord);
                    if (tag == null) return null;
                    boolean channels = tag.hasKey("usedChannels", NBT.TAG_INT)
                        && tag.hasKey("maxChannels", NBT.TAG_INT);
                    var state = tag.getIntArray(P2PStateWailaDataProvider.TAG_P2P_STATE);
                    boolean tunnel = state.length == 2
                        && tag.hasKey(P2PStateWailaDataProvider.TAG_P2P_FREQUENCY, NBT.TAG_LONG);
                    boolean bus = tag.hasKey("BusSpeed", NBT.TAG_INT);
                    if (!channels && !tunnel && !bus) return null;
                    return new PartStatus(
                        side,
                        channels ? tag.getInteger("usedChannels") : -1,
                        channels ? tag.getInteger("maxChannels") : -1,
                        tunnel ? state[0] : -1,
                        tunnel ? state[1] : 0,
                        tunnel ? tag.getLong(P2PStateWailaDataProvider.TAG_P2P_FREQUENCY) : 0,
                        bus ? tag.getInteger("BusSpeed") : -1);
                }
            }
            return null;
        }

        @Optional.Method(modid = Mods.Id.WAILA)
        private static NBTTagCompound display(Object provider, TileEntity tile, MovingObjectPosition hit,
            ItemStack stack, PartStatus status) {
            if (!(provider instanceof PartWailaDataProvider)) return null;
            var selected = select(tile, hit);
            if (selected == null || !selected.inspectable() || selected.side() != status.mount()) return null;
            var part = (IPart) selected.part();
            if (!stack.isItemEqual(part.getItemStack(PartItemStack.World))) return null;
            var tag = new NBTTagCompound();
            if (part instanceof IUsedChannelProvider) {
                if (status.used() < 0) return null;
                tag.setInteger("usedChannels", status.used());
                tag.setInteger("maxChannels", status.capacity());
            }
            if (part instanceof PartP2PTunnel && status.state() >= 0) {
                tag.setIntArray(
                    P2PStateWailaDataProvider.TAG_P2P_STATE,
                    new int[] { status.state(), status.outputs() });
                tag.setLong(P2PStateWailaDataProvider.TAG_P2P_FREQUENCY, status.frequency());
            }
            if (part instanceof PartSharedItemBus<?>bus && status.rate() >= 0) {
                tag.setInteger("BusSpeed", status.rate());
                tag.setString(
                    "Unit",
                    bus.getStackType()
                        .getDisplayUnit());
            }
            return tag.hasNoTags() ? null : tag;
        }
    }
}
