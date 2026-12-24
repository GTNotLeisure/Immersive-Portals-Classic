package dev.immersiveportals.classic.net;

import java.util.UUID;

import net.minecraft.block.Block;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.util.MovingObjectPosition;
import net.minecraft.world.IBlockAccess;

import cpw.mods.fml.common.network.simpleimpl.IMessage;
import cpw.mods.fml.common.network.simpleimpl.IMessageHandler;
import cpw.mods.fml.common.network.simpleimpl.MessageContext;
import dev.immersiveportals.classic.client.ClientPortals;
import dev.immersiveportals.classic.client.PortalInspection;
import dev.immersiveportals.classic.portal.PortalRay;
import io.netty.buffer.ByteBuf;

public class InspectReply implements IMessage {

    public enum Energy {
        NONE,
        EU,
        RF,
        AE
    }

    public record Status(Energy energy, long stored, long capacity, int progress) {

        public static Status of(Energy energy, long stored, long capacity, double progress) {
            int amount = Double.isFinite(progress) && progress >= 0 ? (int) Math.min(1000, progress * 1000) : -1;
            if (energy == Energy.NONE || capacity <= 0 || stored < 0) {
                return amount < 0 ? null : new Status(Energy.NONE, 0, 0, amount);
            }
            return new Status(energy, stored, capacity, amount);
        }
    }

    /**
     * Only numeric values cross the wire. A capacity of -1 indicates an unbounded cable when usage is present.
     */
    public record PartStatus(int mount, int used, int capacity, int state, int outputs, long frequency, int rate) {

        public boolean valid() {
            return mount >= 0 && mount <= 6
                && used >= -1
                && capacity >= -1
                && (used >= 0 || capacity == -1)
                && state >= -1
                && state <= 2
                && outputs >= 0
                && (state == 2) == (outputs > 0)
                && (state >= 0 || frequency == 0)
                && rate >= -1
                && (used >= 0 || state >= 0 || rate >= 0);
        }
    }

    public record Key(UUID face, int dimension, int x, int y, int z, int block, int metadata) {

        public static Key at(PortalRay ray, MovingObjectPosition hit, IBlockAccess world) {
            int x = hit.blockX, y = hit.blockY, z = hit.blockZ;
            return new Key(
                ray.face()
                    .portal()
                    .id(),
                ray.dimension(),
                x,
                y,
                z,
                Block.getIdFromBlock(world.getBlock(x, y, z)),
                world.getBlockMetadata(x, y, z));
        }
    }

    private Key key;
    private int item;
    private int damage;
    private Status status;
    private PartStatus part;
    private int request;

    public InspectReply() {}

    public InspectReply(Key key, ItemStack stack) {
        this(key, stack, null);
    }

    public InspectReply(Key key, ItemStack stack, Status status) {
        this(key, stack, status, 0);
    }

    public InspectReply(Key key, ItemStack stack, Status status, int request) {
        this.key = key;
        this.status = status;
        this.request = request;
        item = Item.getIdFromItem(stack.getItem());
        damage = stack.getItemDamage();
    }

    public InspectReply(Key key, ItemStack stack, int request, PartStatus part) {
        this(key, stack, null, request);
        if (request <= 0 || part == null || !part.valid())
            throw new IllegalArgumentException("Invalid portal part sample");
        this.part = part;
    }

    @Override
    public void fromBytes(ByteBuf in) {
        key = null;
        status = null;
        part = null;
        request = 0;
        int size = in.readableBytes();
        boolean tagged = size == 49 || size == 68 || size == 75;
        if (!tagged && size != 45 && size != 64) return;
        key = new Key(
            new UUID(in.readLong(), in.readLong()),
            in.readInt(),
            in.readInt(),
            in.readUnsignedByte(),
            in.readInt(),
            in.readInt(),
            in.readInt());
        item = in.readInt();
        damage = in.readInt();
        if (tagged) {
            request = in.readInt();
            if (request <= 0) {
                key = null;
                return;
            }
        }
        if (size == 75) {
            part = new PartStatus(
                in.readUnsignedByte(),
                in.readInt(),
                in.readInt(),
                in.readByte(),
                in.readInt(),
                in.readLong(),
                in.readInt());
            if (!part.valid()) key = null;
        } else if (in.isReadable()) {
            int unit = in.readUnsignedByte();
            long stored = in.readLong(), capacity = in.readLong();
            int progress = in.readShort();
            if (unit >= Energy.values().length || progress < -1
                || progress > 1000
                || stored < 0
                || capacity < 0
                || (unit == Energy.NONE.ordinal() ? stored != 0 || capacity != 0 || progress < 0 : capacity == 0)) {
                key = null;
                return;
            }
            status = new Status(Energy.values()[unit], stored, capacity, progress);
        }
    }

    @Override
    public void toBytes(ByteBuf out) {
        out.writeLong(
            key.face()
                .getMostSignificantBits())
            .writeLong(
                key.face()
                    .getLeastSignificantBits())
            .writeInt(key.dimension())
            .writeInt(key.x())
            .writeByte(key.y())
            .writeInt(key.z())
            .writeInt(key.block())
            .writeInt(key.metadata())
            .writeInt(item)
            .writeInt(damage);
        if (request > 0) out.writeInt(request);
        if (part != null) {
            out.writeByte(part.mount())
                .writeInt(part.used())
                .writeInt(part.capacity())
                .writeByte(part.state())
                .writeInt(part.outputs())
                .writeLong(part.frequency())
                .writeInt(part.rate());
        } else if (status != null) {
            out.writeByte(
                status.energy()
                    .ordinal())
                .writeLong(status.stored())
                .writeLong(status.capacity())
                .writeShort(status.progress());
        }
    }

    public static class Handler implements IMessageHandler<InspectReply, IMessage> {

        @Override
        public IMessage onMessage(InspectReply message, MessageContext context) {
            if (message.key != null) ClientPortals.enqueue(
                context,
                () -> PortalInspection
                    .accept(message.key, message.item, message.damage, message.status, message.request, message.part));
            return null;
        }
    }
}
