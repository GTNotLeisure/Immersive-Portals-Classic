package dev.immersiveportals.classic.net;

import java.util.UUID;
import java.util.WeakHashMap;

import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.server.MinecraftServer;

import cpw.mods.fml.common.network.simpleimpl.IMessage;
import cpw.mods.fml.common.network.simpleimpl.IMessageHandler;
import cpw.mods.fml.common.network.simpleimpl.MessageContext;
import cpw.mods.fml.relauncher.Side;
import dev.immersiveportals.classic.compat.MachineInspection;
import dev.immersiveportals.classic.compat.Protection;
import dev.immersiveportals.classic.compat.WailaParts;
import dev.immersiveportals.classic.config.PortalConfig;
import dev.immersiveportals.classic.portal.PortalRay;
import dev.immersiveportals.classic.server.PortalInteraction;
import dev.immersiveportals.classic.server.PortalInteraction.Target;
import dev.immersiveportals.classic.server.PortalPick;
import dev.immersiveportals.classic.server.PortalStreaming;
import io.netty.buffer.ByteBuf;

public class InspectRequest implements IMessage {

    private static final WeakHashMap<EntityPlayerMP, Integer> LAST = new WeakHashMap<>();

    private UUID face;
    private boolean liquids;
    private boolean details;
    private int request;
    private int side;
    private int part;
    private int mount = -1;

    public InspectRequest() {}

    public InspectRequest(UUID face, boolean liquids) {
        this(face, liquids, false);
    }

    public InspectRequest(UUID face, boolean liquids, boolean details) {
        this(face, liquids, details, 0);
    }

    public InspectRequest(UUID face, boolean liquids, boolean details, int request) {
        this.face = face;
        this.liquids = liquids;
        this.details = details;
        this.request = request;
    }

    public InspectRequest(UUID face, boolean liquids, int request, int side, int part, int mount) {
        this(face, liquids, true, request);
        if (request <= 0 || side < 0 || side > 5 || mount < 0 || mount > 6)
            throw new IllegalArgumentException("Invalid portal part address");
        this.side = side;
        this.part = part;
        this.mount = mount;
    }

    @Override
    public void fromBytes(ByteBuf in) {
        face = null;
        details = false;
        request = 0;
        mount = -1;
        int size = in.readableBytes();
        if (size != 17 && size != 18 && size != 22 && size != 28) return;
        face = new UUID(in.readLong(), in.readLong());
        liquids = in.readBoolean();
        if (in.isReadable()) {
            details = in.readUnsignedByte() == 1;
            if (!details) face = null;
            if (in.isReadable()) {
                request = in.readInt();
                if (request <= 0) face = null;
                if (size == 28) {
                    side = in.readUnsignedByte();
                    part = in.readInt();
                    mount = in.readUnsignedByte();
                    if (side > 5 || mount > 6) face = null;
                }
            }
        }
    }

    @Override
    public void toBytes(ByteBuf out) {
        out.writeLong(face.getMostSignificantBits())
            .writeLong(face.getLeastSignificantBits())
            .writeBoolean(liquids);
        if (details) out.writeByte(1);
        if (details && request > 0) out.writeInt(request);
        if (mount >= 0) out.writeByte(side)
            .writeInt(part)
            .writeByte(mount);
    }

    private void inspect(EntityPlayerMP player) {
        if (!PortalConfig.useThroughPortals || !player.isEntityAlive()
            || player.isPlayerSleeping()
            || player.openContainer != player.inventoryContainer
            || PortalRay.editing(player)) return;
        int now = MinecraftServer.getServer()
            .getTickCounter();
        if (now - LAST.getOrDefault(player, now - 4) < 4) return;
        LAST.put(player, now);
        var target = PortalInteraction.resolve(player, face, liquids);
        if (target == null || target.tile() == null
            || !target.block()
                .hasTileEntity(target.metadata())
            || !observed(target)
            || mount >= 0 && (side != target.hit().sideHit || part != PortalRay.part(target.hit()))) return;
        PortalInteraction.inspect(target, () -> respond(target));
    }

    private static boolean observed(Target target) {
        var player = target.player();
        var hit = target.hit();
        if (!Protection.allowItem(player, target.world(), hit.blockX, hit.blockZ)) return false;
        int cx = hit.blockX >> 4, cz = hit.blockZ >> 4;
        if (target.world() == player.worldObj && PortalStreaming.canOpenTile(player, cx, cz)) return true;
        var observers = PortalStreaming.observers();
        return observers != null && observers.watches(
            player,
            new ColumnPos(
                target.ray()
                    .dimension(),
                cx,
                cz));
    }

    private void respond(Target target) {
        var key = InspectReply.Key.at(target.ray(), target.hit(), target.world());
        InspectReply reply;
        if (mount >= 0) {
            reply = WailaParts.read(target, key, request, mount);
        } else {
            var stack = PortalPick.blockStack(target);
            if (stack == null || stack.getItem() == null) return;
            reply = new InspectReply(key, stack, details ? MachineInspection.read(target) : null, request);
        }
        if (reply != null && target.currentBlock(liquids) && PortalInteraction.canAccess(target) && observed(target))
            PortalNetwork.send(reply, target.player());
    }

    public static void forget(EntityPlayerMP player) {
        LAST.remove(player);
    }

    public static void clear() {
        LAST.clear();
    }

    public static class Handler implements IMessageHandler<InspectRequest, IMessage> {

        @Override
        public IMessage onMessage(InspectRequest message, MessageContext context) {
            if (context.side != Side.SERVER || message.face == null) return null;
            var handler = context.getServerHandler();
            var player = handler == null ? null : handler.playerEntity;
            if (player != null) PortalNetwork.enqueue(player, () -> message.inspect(player));
            return null;
        }
    }
}
