package dev.immersiveportals.classic.server;

import java.io.IOException;
import java.lang.ref.WeakReference;
import java.util.Arrays;
import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;

import net.minecraft.client.Minecraft;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.item.ItemStack;
import net.minecraft.network.Packet;
import net.minecraft.network.PacketBuffer;
import net.minecraft.network.play.client.C12PacketUpdateSign;
import net.minecraft.tileentity.TileEntitySign;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;
import net.minecraft.world.WorldSettings.GameType;
import net.minecraftforge.common.util.ForgeDirection;

import cpw.mods.fml.relauncher.Side;
import cpw.mods.fml.relauncher.SideOnly;
import dev.immersiveportals.classic.ImmersivePortals;
import dev.immersiveportals.classic.api.PortalStructure.Cell;
import dev.immersiveportals.classic.api.remote.RemoteCalls;
import dev.immersiveportals.classic.api.remote.RemoteEntry;
import dev.immersiveportals.classic.api.remote.RemoteSide;
import dev.immersiveportals.classic.compat.Protection;
import dev.immersiveportals.classic.config.PortalConfig;
import dev.immersiveportals.classic.portal.MenuTile;
import dev.immersiveportals.classic.portal.PortalRay;
import dev.immersiveportals.classic.server.PortalInteraction.Target;
import io.netty.buffer.Unpooled;

public class PortalSigns {

    private static final String OPEN = "ipclassic:sign/open";
    private static final String UPDATE = "ipclassic:sign/update";
    private static final int MAX_BYTES = 4096;
    private static final Map<EntityPlayerMP, Edit> EDITS = new WeakHashMap<>();
    private static final ThreadLocal<Delivery> WRITING = new ThreadLocal<>();

    private PortalSigns() {}

    private record Delivery(EntityPlayerMP player, C12PacketUpdateSign packet, WorldServer world) {}

    private record Edit(UUID id, WeakReference<World> source, WeakReference<TileEntitySign> tile, PortalRay ray,
        MenuTile address, int side, String[] initial, ItemStack item, GameType mode, int started) {

        private boolean current(EntityPlayerMP player) {
            return player.worldObj == source.get() && player.isEntityAlive()
                && !player.isPlayerSleeping()
                && player.openContainer == player.inventoryContainer
                && !player.isUsingItem()
                && player.theItemInWorldManager.getGameType() == mode
                && player.ticksExisted - started < 6000;
        }

        private boolean permitted(EntityPlayerMP player, TileEntitySign sign, WorldServer world) {
            if (!PortalConfig.useThroughPortals || !current(player)) return false;
            int x = address.x(), y = address.y(), z = address.z();
            var face = ForgeDirection.getOrientation(side);
            var target = PortalInteraction.resolve(
                player,
                ray.face()
                    .portal()
                    .id(),
                false);
            return target != null && target.world() == world
                && ray.samePath(target.ray())
                && (target.tile() == sign || target.atBlock(x - face.offsetX, y - face.offsetY, z - face.offsetZ)
                    && PortalInteraction.canAccess(target))
                && Protection.allowUse(player, world, x, y, z)
                && Protection.allowEdit(player, world, x, y, z)
                && Protection.allowItem(player, world, x, z, item)
                && player.canPlayerEdit(x, y, z, side, item)
                && target.routeOpen()
                && address.matches(world, sign)
                && sign.func_145914_a()
                && sign.func_145911_b() == null
                && Arrays.equals(initial, sign.signText);
        }
    }

    protected static void open(Target target, TileEntitySign sign, ItemStack item) {
        var player = target.player();
        var world = target.world();
        int x = sign.xCoord, y = sign.yCoord, z = sign.zCoord;
        if (!target.routeOpen() || new Cell(world, x, y, z).tile() != sign
            || !sign.func_145914_a()
            || sign.func_145911_b() != null) return;
        var block = world.getBlock(x, y, z);
        if (block != Blocks.standing_sign && block != Blocks.wall_sign) return;
        var id = UUID.randomUUID();
        var address = new MenuTile(world.provider.dimensionId, x, y, z, block, world.getBlockMetadata(x, y, z));
        var edit = new Edit(
            id,
            new WeakReference<>(player.worldObj),
            new WeakReference<>(sign),
            target.ray(),
            address,
            target.hit().sideHit,
            sign.signText.clone(),
            item,
            player.theItemInWorldManager.getGameType(),
            player.ticksExisted);
        if (!edit.current(player)) return;
        EDITS.put(player, edit);
        RemoteCalls.callClient(
            player,
            OPEN,
            id,
            player.dimension,
            x,
            y,
            z,
            block == Blocks.standing_sign,
            address.metadata(),
            sign.signText[0],
            sign.signText[1],
            sign.signText[2],
            sign.signText[3]);
    }

    protected static void forget(EntityPlayerMP player) {
        EDITS.remove(player);
    }

    @RemoteEntry(value = RemoteSide.SERVER, name = UPDATE)
    public static void update(EntityPlayerMP player, UUID id, byte[] payload) {
        var edit = EDITS.get(player);
        if (edit == null || !edit.id()
            .equals(id) || WRITING.get() != null) return;
        EDITS.remove(player);
        var sign = edit.tile()
            .get();
        if (sign == null || !(sign.getWorldObj() instanceof WorldServer world)
            || payload == null
            || payload.length > MAX_BYTES
            || payload.length < 14) return;
        var buffer = new PacketBuffer(Unpooled.wrappedBuffer(payload));
        var packet = new C12PacketUpdateSign();
        try {
            packet.readPacketData(buffer);
            var address = edit.address();
            if (buffer.isReadable() || packet.func_149588_c() != address.x()
                || packet.func_149586_d() != address.y()
                || packet.func_149585_e() != address.z()) return;
        } catch (IOException | RuntimeException invalid) {
            return;
        } finally {
            buffer.release();
        }
        if (!edit.permitted(player, sign, world)) return;
        WRITING.set(new Delivery(player, packet, world));
        try {
            sign.func_145912_a(player);
            player.playerNetServerHandler.processUpdateSign(packet);
        } finally {
            WRITING.remove();
            if (sign.func_145911_b() == player) sign.func_145912_a(null);
        }
    }

    public static void clear() {
        EDITS.clear();
    }

    public static WorldServer destination(WorldServer original, EntityPlayerMP player, C12PacketUpdateSign packet) {
        var active = WRITING.get();
        return active != null && active.player() == player && active.packet() == packet ? active.world() : original;
    }

    @SideOnly(Side.CLIENT)
    private static class Preview extends TileEntitySign {

        private final EntityPlayer editor;
        private final UUID id;

        private Preview(EntityPlayer editor, UUID id) {
            this.editor = editor;
            this.id = id;
        }
    }

    @SideOnly(Side.CLIENT)
    @RemoteEntry(value = RemoteSide.CLIENT, name = OPEN)
    public static void receive(UUID id, int dimension, int x, int y, int z, boolean standing, int metadata,
        String first, String second, String third, String fourth) {
        var client = Minecraft.getMinecraft();
        var player = client.thePlayer;
        if (player == null || !player.isEntityAlive()
            || player.dimension != dimension
            || client.currentScreen != null
            || player.openContainer != player.inventoryContainer
            || id == null
            || metadata < 0
            || metadata > 15
            || first == null
            || second == null
            || third == null
            || fourth == null) return;
        var sign = new Preview(player, id);
        sign.xCoord = x;
        sign.yCoord = y;
        sign.zCoord = z;
        sign.blockType = standing ? Blocks.standing_sign : Blocks.wall_sign;
        sign.blockMetadata = metadata;
        sign.signText = new String[] { first, second, third, fourth };
        player.func_146100_a(sign);
    }

    @SideOnly(Side.CLIENT)
    public static boolean sendLocally(TileEntitySign sign, Packet packet) {
        if (!(sign instanceof Preview preview)) return true;
        if (preview.editor != Minecraft.getMinecraft().thePlayer || !(packet instanceof C12PacketUpdateSign))
            return false;
        var buffer = new PacketBuffer(Unpooled.buffer(128, MAX_BYTES));
        try {
            packet.writePacketData(buffer);
            byte[] data = new byte[buffer.readableBytes()];
            buffer.readBytes(data);
            RemoteCalls.callServer(UPDATE, preview.id, data);
        } catch (IOException | IndexOutOfBoundsException error) {
            ImmersivePortals.LOG.warn("Unable to encode remote sign text", error);
        } finally {
            buffer.release();
        }
        return false;
    }
}
