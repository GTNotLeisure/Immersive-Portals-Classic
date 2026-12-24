package dev.immersiveportals.classic.net;

import cpw.mods.fml.common.network.simpleimpl.IMessage;
import cpw.mods.fml.common.network.simpleimpl.IMessageHandler;
import cpw.mods.fml.common.network.simpleimpl.MessageContext;
import dev.immersiveportals.classic.client.ClientPortals;
import dev.immersiveportals.classic.client.render.PortalBlockEffects;
import dev.immersiveportals.classic.core.math.Vec3D;
import io.netty.buffer.ByteBuf;

public class BlockEffectMessage implements IMessage {

    private static final int PART = 0x40;
    private static final int TRACE = 0x80;

    public enum Kind {
        HIT,
        BREAK,
        PLACE,
        SWITCH_ON,
        SWITCH_OFF,
        OPEN,
        CLOSE,
        EXTINGUISH,
        CHIP
    }

    /**
     * A native hit with mod-specific state is reconstructed locally. Its data never leaves its world.
     */
    public record Contact(int part, Vec3D direction) {}

    public record Effect(Kind kind, int source, int dimension, int x, int y, int z, int blockId, int metadata, int side,
        Vec3D impact, Vec3D sound, Contact contact) {

        public Effect(Kind kind, int source, int dimension, int x, int y, int z, int blockId, int metadata, int side,
            Vec3D impact, Vec3D sound) {
            this(kind, source, dimension, x, y, z, blockId, metadata, side, impact, sound, null);
        }
    }

    private Effect effect;

    public BlockEffectMessage() {}

    public BlockEffectMessage(Effect effect) {
        this.effect = effect;
    }

    @Override
    public void fromBytes(ByteBuf buf) {
        int kind = buf.readUnsignedByte();
        int source = buf.readInt(), dimension = buf.readInt();
        int x = buf.readInt(), y = buf.readUnsignedByte(), z = buf.readInt();
        int block = buf.readInt(), metadata = buf.readInt(), side = buf.readUnsignedByte();
        Contact contact = null;
        Vec3D impact;
        if ((side & PART) != 0) {
            int part = buf.readInt();
            var offset = new Vec3D(buf.readFloat(), buf.readFloat(), buf.readFloat());
            if (!offset.isFinite() || offset.maxAbsComponent() > 8)
                throw new IllegalArgumentException("Invalid portal contact point");
            impact = offset.add(x, y, z);
            Vec3D direction = null;
            if ((side & TRACE) != 0) {
                var axis = new Vec3D(buf.readShort(), buf.readShort(), buf.readShort());
                if (Math.abs(axis.length() - Short.MAX_VALUE) > 1)
                    throw new IllegalArgumentException("Invalid portal contact direction");
                direction = axis.normalized();
            }
            contact = new Contact(part, direction);
            side &= ~(PART | TRACE);
        } else {
            impact = new Vec3D(
                x + buf.readUnsignedByte() / 255.0,
                y + buf.readUnsignedByte() / 255.0,
                z + buf.readUnsignedByte() / 255.0);
        }
        var sound = buf.readableBytes() == 24 ? new Vec3D(buf.readDouble(), buf.readDouble(), buf.readDouble()) : null;
        if (kind >= Kind.values().length || block <= 0
            || side > 5
            || sound != null && !sound.isFinite()
            || buf.isReadable()) {
            throw new IllegalArgumentException("Invalid portal block effect");
        }
        effect = new Effect(
            Kind.values()[kind],
            source,
            dimension,
            x,
            y,
            z,
            block,
            metadata,
            side,
            impact,
            sound,
            contact);
    }

    @Override
    public void toBytes(ByteBuf buf) {
        buf.writeByte(
            effect.kind()
                .ordinal())
            .writeInt(effect.source())
            .writeInt(effect.dimension())
            .writeInt(effect.x())
            .writeByte(effect.y())
            .writeInt(effect.z())
            .writeInt(effect.blockId())
            .writeInt(effect.metadata());
        var impact = effect.impact();
        var contact = effect.contact();
        if (contact == null) {
            buf.writeByte(effect.side())
                .writeByte(fraction(impact.x() - effect.x()))
                .writeByte(fraction(impact.y() - effect.y()))
                .writeByte(fraction(impact.z() - effect.z()));
        } else {
            var direction = contact.direction();
            buf.writeByte(effect.side() | PART | (direction == null ? 0 : TRACE))
                .writeInt(contact.part())
                .writeFloat((float) (impact.x() - effect.x()))
                .writeFloat((float) (impact.y() - effect.y()))
                .writeFloat((float) (impact.z() - effect.z()));
            if (direction != null) buf.writeShort(component(direction.x()))
                .writeShort(component(direction.y()))
                .writeShort(component(direction.z()));
        }
        if (effect.sound() != null) buf.writeDouble(
            effect.sound()
                .x())
            .writeDouble(
                effect.sound()
                    .y())
            .writeDouble(
                effect.sound()
                    .z());
    }

    private static int fraction(double value) {
        return (int) Math.round(255 * Math.max(0, Math.min(1, value)));
    }

    private static int component(double value) {
        return (int) Math.round(value * Short.MAX_VALUE);
    }

    public static class Handler implements IMessageHandler<BlockEffectMessage, IMessage> {

        @Override
        public IMessage onMessage(BlockEffectMessage packet, MessageContext context) {
            ClientPortals.enqueue(context, () -> PortalBlockEffects.receive(packet.effect));
            return null;
        }
    }
}
