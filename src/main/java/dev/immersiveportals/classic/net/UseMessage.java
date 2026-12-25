package dev.immersiveportals.classic.net;

import java.util.UUID;

import net.minecraft.util.MovingObjectPosition;

import cpw.mods.fml.common.network.simpleimpl.IMessage;
import cpw.mods.fml.common.network.simpleimpl.IMessageHandler;
import cpw.mods.fml.common.network.simpleimpl.MessageContext;
import cpw.mods.fml.relauncher.Side;
import dev.immersiveportals.classic.portal.PortalRay;
import dev.immersiveportals.classic.server.PortalInteraction;
import io.netty.buffer.ByteBuf;

public class UseMessage implements IMessage {

    public enum Action {
        USE,
        ATTACK,
        MINE,
        STOP,
        PICK,
        USE_MACHINE
    }

    public record Aim(int slot, int x, int y, int z, int side, int part) {

        public Aim(int slot, int x, int y, int z, int side) {
            this(slot, x, y, z, side, -1);
        }

        public static Aim at(int slot, MovingObjectPosition hit) {
            return hit.entityHit == null
                ? new Aim(slot, hit.blockX, hit.blockY, hit.blockZ, hit.sideHit, PortalRay.part(hit))
                : new Aim(slot, hit.entityHit.getEntityId(), -1, 0, -1);
        }

        public boolean matches(int selected, MovingObjectPosition hit) {
            if (selected != slot) return false;
            if (hit.entityHit != null)
                return y == -1 && x == hit.entityHit.getEntityId() && z == 0 && side == -1 && part == -1;
            return x == hit.blockX && y == hit.blockY
                && z == hit.blockZ
                && side == hit.sideHit
                && part == PortalRay.part(hit);
        }
    }

    private UUID face;
    private Action action;
    private Aim aim;
    private int request;

    public UseMessage() {}

    public UseMessage(UUID face) {
        this(face, Action.USE, null);
    }

    public UseMessage(UUID face, Action action, Aim aim) {
        this(face, action, aim, 0);
    }

    public UseMessage(UUID face, Action action, Aim aim, int request) {
        this.face = face;
        this.action = action;
        this.aim = aim;
        this.request = request;
    }

    @Override
    public void fromBytes(ByteBuf in) {
        action = null;
        request = 0;
        aim = null;
        int length = in.readableBytes();
        if (length != 16 && length != 17 && length != 31 && length != 35 && length != 39) return;
        face = new UUID(in.readLong(), in.readLong());
        if (!in.isReadable()) {
            action = Action.USE;
            return;
        }
        int id = in.readUnsignedByte();
        if (id >= Action.values().length) return;
        if (id == Action.STOP.ordinal()) {
            if (!in.isReadable()) action = Action.STOP;
        } else if (length >= 31) {
            int slot = in.readUnsignedByte();
            int x = in.readInt(), y = in.readInt(), z = in.readInt();
            int side = in.readByte();
            if (length >= 35) {
                request = in.readInt();
                if (request != 0 && id != Action.USE.ordinal() && id != Action.USE_MACHINE.ordinal()) return;
            }
            int part = length == 39 ? in.readInt() : -1;
            if (slot >= 9 || y < -1 || y >= 256 || side < -1 || side > 5) return;
            if (y == -1 ? side != -1 || z != 0 || part != -1 : side < 0) return;
            aim = new Aim(slot, x, y, z, side, part);
            action = Action.values()[id];
        }
    }

    @Override
    public void toBytes(ByteBuf out) {
        out.writeLong(face.getMostSignificantBits())
            .writeLong(face.getLeastSignificantBits());
        if (action == Action.USE && aim == null) return;
        out.writeByte(action.ordinal());
        if (aim != null) {
            out.writeByte(aim.slot())
                .writeInt(aim.x())
                .writeInt(aim.y())
                .writeInt(aim.z())
                .writeByte(aim.side());
            if (request != 0 || aim.part() != -1) out.writeInt(request);
            if (aim.part() != -1) out.writeInt(aim.part());
        }
    }

    public static class Handler implements IMessageHandler<UseMessage, IMessage> {

        @Override
        public IMessage onMessage(UseMessage message, MessageContext context) {
            if (context.side != Side.SERVER || message.action == null) return null;
            var handler = context.getServerHandler();
            var player = handler == null ? null : handler.playerEntity;
            if (player != null) {
                PortalNetwork.enqueue(
                    player,
                    () -> PortalInteraction
                        .perform(player, message.face, message.action, message.aim, message.request));
            }
            return null;
        }
    }
}
