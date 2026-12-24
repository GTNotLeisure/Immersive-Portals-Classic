package dev.immersiveportals.classic.compat;

import java.lang.ref.WeakReference;
import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;

import net.blay09.mods.waystones.PlayerWaystoneData;
import net.blay09.mods.waystones.WaystoneManager;
import net.blay09.mods.waystones.Waystones;
import net.blay09.mods.waystones.block.BlockWaystone;
import net.blay09.mods.waystones.block.TileWaystone;
import net.blay09.mods.waystones.client.gui.GuiWarpStone;
import net.blay09.mods.waystones.client.gui.GuiWarpStone.TeleportSource;
import net.blay09.mods.waystones.network.handler.HandlerRenameWaystone;
import net.blay09.mods.waystones.network.message.MessageRenameWaystone;
import net.blay09.mods.waystones.util.WaystoneEntry;
import net.minecraft.block.Block;
import net.minecraft.client.Minecraft;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.server.MinecraftServer;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.ChatComponentTranslation;
import net.minecraft.util.ChunkCoordinates;
import net.minecraftforge.common.util.FakePlayer;
import net.minecraftforge.common.util.ForgeDirection;

import cpw.mods.fml.common.Optional;
import cpw.mods.fml.relauncher.Side;
import cpw.mods.fml.relauncher.SideOnly;
import dev.immersiveportals.classic.api.PortalStructure.Cell;
import dev.immersiveportals.classic.api.remote.RemoteCalls;
import dev.immersiveportals.classic.api.remote.RemoteEntry;
import dev.immersiveportals.classic.api.remote.RemoteSide;
import dev.immersiveportals.classic.client.MenuWorld;
import dev.immersiveportals.classic.config.PortalConfig;
import dev.immersiveportals.classic.mixins.early.AccessorPortalMessageContext;
import dev.immersiveportals.classic.portal.MenuTile;
import dev.immersiveportals.classic.portal.PortalRay;
import dev.immersiveportals.classic.server.PortalInteraction;
import dev.immersiveportals.classic.server.PortalInteraction.Target;

public class WaystoneMenu {

    private static final String OPEN = "ipclassic:waystone/open";
    private static final String NAME = "ipclassic:waystone/name";
    private static final String RENAMED = "ipclassic:waystone/renamed";
    private static final Map<EntityPlayerMP, Visit> VISITS = new WeakHashMap<>();

    private WaystoneMenu() {}

    private record Visit(UUID id, PortalRay ray, MenuTile address, WeakReference<TileEntity> tile, String name,
        int tick) {

        private boolean current(EntityPlayerMP player) {
            if (!PortalConfig.useThroughPortals || !player.isEntityAlive()
                || player.isPlayerSleeping()
                || player.openContainer != player.inventoryContainer
                || player.isUsingItem()
                || player.ticksExisted - tick > 6000) return false;
            var target = PortalInteraction.resolve(
                player,
                ray.face()
                    .portal()
                    .id(),
                false);
            var stone = tile.get();
            return target != null && stone != null
                && ray.samePath(target.ray())
                && address.matches(target.world(), stone)
                && base(target) == stone
                && permitted(target, stone)
                && target.currentBlock(false);
        }
    }

    @Optional.Method(modid = Mods.Id.WAYSTONES)
    public static boolean handles(Block block) {
        return block instanceof BlockWaystone;
    }

    public static boolean upper(Target target) {
        return target.metadata() == ForgeDirection.UNKNOWN.ordinal() && handles(target.block()) && base(target) != null;
    }

    @Optional.Method(modid = Mods.Id.WAYSTONES)
    private static TileEntity base(Target target) {
        if (!handles(target.block())) return null;
        if (target.tile() instanceof TileWaystone stone) return stone;
        var hit = target.hit();
        if (target.metadata() != ForgeDirection.UNKNOWN.ordinal() || hit.blockY <= 0) return null;
        var below = new Cell(target.world(), hit.blockX, hit.blockY - 1, hit.blockZ).tile();
        return below instanceof TileWaystone ? below : null;
    }

    private static boolean permitted(Target target, TileEntity stone) {
        var player = target.player();
        var world = target.world();
        int x = stone.xCoord, y = stone.yCoord, z = stone.zCoord;
        return PortalInteraction.canAccess(target) && Protection.allowUse(player, world, x, y, z)
            && Protection.allowEdit(player, world, x, y, z)
            && Protection.allowItem(player, world, x, z)
            && player.canPlayerEdit(x, y, z, target.hit().sideHit, player.getHeldItem());
    }

    @Optional.Method(modid = Mods.Id.WAYSTONES)
    public static boolean activate(Target target, float dx, float dy, float dz) {
        var player = target.player();
        VISITS.remove(player);
        if (!(base(target) instanceof TileWaystone stone) || !permitted(target, stone)) return false;
        var world = target.world();
        var hit = target.hit();
        String before = stone.getWaystoneName();
        boolean select = !before.isEmpty()
            && (player.isSneaking() || WaystoneManager.playerActivatedWaystone(player, stone));
        if (!target.block()
            .onBlockActivated(world, hit.blockX, hit.blockY, hit.blockZ, player, hit.sideHit, dx, dy, dz)) return false;
        String name = stone.getWaystoneName();
        if (!select && !name.isEmpty() || Waystones.getConfig().creativeModeOnly && !player.capabilities.isCreativeMode)
            return true;
        var address = MenuTile.at(world, stone.xCoord, stone.yCoord, stone.zCoord);
        if (!address.matches(world, stone) || !target.currentBlock(false)) return true;
        var id = UUID.randomUUID();
        var state = new NBTTagCompound();
        stone.writeToNBT(state);
        VISITS.put(player, new Visit(id, target.ray(), address, new WeakReference<>(stone), name, player.ticksExisted));
        RemoteCalls.callClient(
            player,
            OPEN,
            id,
            player.dimension,
            address.dimension(),
            address.x(),
            address.y(),
            address.z(),
            Block.getIdFromBlock(address.block()),
            address.metadata(),
            name,
            state.getBoolean("VillageWaystone"));
        return true;
    }

    /*
     * Only validate the clicked source. Destination selection, cost, cooldown and travel stay in Waystones-X.
     */
    @Optional.Method(modid = Mods.Id.WAYSTONES)
    public static boolean accepts(EntityPlayerMP player, WaystoneEntry source) {
        var visit = VISITS.get(player);
        if (visit == null || visit.name()
            .isEmpty()
            || !visit.name()
                .equals(source.getName()))
            return false;
        var address = visit.address();
        var pos = source.getPos();
        if (source.getDimensionId() != address.dimension() || pos.getX() != address.x()
            || pos.getY() != address.y()
            || pos.getZ() != address.z()) return false;
        VISITS.remove(player);
        return visit.current(player) && visit.tile()
            .get() instanceof TileWaystone stone
            && visit.name()
                .equals(stone.getWaystoneName())
            && WaystoneManager.playerActivatedWaystone(player, stone);
    }

    @Optional.Method(modid = Mods.Id.WAYSTONES)
    @RemoteEntry(value = RemoteSide.SERVER, name = NAME)
    public static void name(EntityPlayerMP player, UUID id, String name, boolean global) {
        var visit = VISITS.get(player);
        if (visit == null || !visit.id()
            .equals(id)
            || name == null
            || name.isBlank()
            || name.length() > 32
            || !visit.current(player)
            || !(visit.tile()
                .get() instanceof TileWaystone stone)
            || !visit.name()
                .equals(stone.getWaystoneName())
            || (global || Waystones.getConfig().creativeModeOnly) && !player.capabilities.isCreativeMode) return;
        if (!visit.name()
            .isEmpty()) {
            if (!global) rename(player, visit, stone, name);
            return;
        }
        VISITS.remove(player);
        if (WaystoneManager.getServerWaystone(name) != null || !global && known(player, name)) {
            player.addChatMessage(new ChatComponentTranslation("waystones:nameOccupied", name));
            return;
        }
        stone.setWaystoneName(name);
        if (Waystones.getConfig().invulnerableWaystones && !(player instanceof FakePlayer)) stone.setWaystoneOwner(
            player.getUniqueID()
                .toString());
        if (global) {
            WaystoneManager.addServerWaystone(new WaystoneEntry(stone));
            for (EntityPlayer online : MinecraftServer.getServer()
                .getConfigurationManager().playerEntityList) WaystoneManager.sendPlayerWaystones(online);
        }
        WaystoneManager.activateWaystone(player, stone);
        if (Waystones.getConfig().setSpawnPoint) spawn(player, stone);
    }

    @Optional.Method(modid = Mods.Id.WAYSTONES)
    private static boolean known(EntityPlayerMP player, String name) {
        for (var entry : PlayerWaystoneData.fromPlayer(player)
            .getWaystones()) {
            if (!entry.isGlobal() && name.equals(entry.getName())) return true;
        }
        return false;
    }

    @Optional.Method(modid = Mods.Id.WAYSTONES)
    private static void rename(EntityPlayerMP player, Visit visit, TileWaystone stone, String name) {
        if (!player.capabilities.isCreativeMode) {
            player.addChatMessage(new ChatComponentTranslation("waystones:renameCreativeOnly"));
            return;
        }
        var source = new WaystoneEntry(stone);
        var global = WaystoneManager.getServerWaystone(visit.name());
        if (global != null && !global.equals(source)) return;
        var context = AccessorPortalMessageContext.ipclassic$create(player.playerNetServerHandler, Side.SERVER);
        new HandlerRenameWaystone().onMessage(new MessageRenameWaystone(source, name), context);
        if (!name.equals(stone.getWaystoneName())) return;
        VISITS.put(player, new Visit(visit.id(), visit.ray(), visit.address(), visit.tile(), name, visit.tick()));
        RemoteCalls.callClient(player, RENAMED, visit.id(), name);
    }

    @SideOnly(Side.CLIENT)
    @Optional.Method(modid = Mods.Id.WAYSTONES)
    @RemoteEntry(value = RemoteSide.CLIENT, name = RENAMED)
    public static void renamed(UUID id, String name) {
        if (!(Minecraft.getMinecraft().currentScreen instanceof GuiWarpStone menu)) return;
        var stone = menu.currentWaystone;
        if (stone != null && stone.getWorldObj() instanceof Preview preview && preview.id.equals(id))
            stone.setWaystoneName(name);
    }

    public static void spawn(EntityPlayer player, TileEntity stone) {
        var world = stone.getWorldObj();
        var facing = ForgeDirection.getOrientation(world.getBlockMetadata(stone.xCoord, stone.yCoord, stone.zCoord));
        player.setSpawnChunk(
            new ChunkCoordinates(
                stone.xCoord + facing.offsetX,
                stone.yCoord + facing.offsetY,
                stone.zCoord + facing.offsetZ),
            true,
            world.provider.dimensionId);
    }

    @SideOnly(Side.CLIENT)
    private static class Preview extends MenuWorld {

        private final UUID id;

        private Preview(UUID id, MenuTile address) {
            super(address);
            this.id = id;
        }
    }

    @SideOnly(Side.CLIENT)
    public static boolean submit(TileEntity stone, String name, boolean global) {
        if (!(stone.getWorldObj() instanceof Preview preview)) return false;
        RemoteCalls.callServer(NAME, preview.id, name, global);
        return true;
    }

    @SideOnly(Side.CLIENT)
    @Optional.Method(modid = Mods.Id.WAYSTONES)
    @RemoteEntry(value = RemoteSide.CLIENT, name = OPEN)
    public static void open(UUID id, int source, int dimension, int x, int y, int z, int blockId, int metadata,
        String name, boolean village) {
        var client = Minecraft.getMinecraft();
        var player = client.thePlayer;
        if (player == null || !player.isEntityAlive()
            || player.dimension != source
            || client.currentScreen != null
            || player.openContainer != player.inventoryContainer) return;
        var block = Block.getBlockById(blockId);
        if (!handles(block)) return;
        var world = new Preview(id, new MenuTile(dimension, x, y, z, block, metadata));
        var stone = (TileWaystone) world.tile();
        var state = new NBTTagCompound();
        state.setInteger("x", x);
        state.setInteger("y", y);
        state.setInteger("z", z);
        state.setString("WaystoneName", name);
        state.setBoolean("VillageWaystone", village);
        stone.readFromNBT(state);
        if (name.isEmpty()) Waystones.proxy.openWaystoneNameEdit(stone);
        else Waystones.proxy.openWaystoneSelection(stone, false, TeleportSource.WAYSTONE);
    }
}
