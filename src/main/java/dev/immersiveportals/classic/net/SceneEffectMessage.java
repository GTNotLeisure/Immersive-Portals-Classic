package dev.immersiveportals.classic.net;

import java.nio.charset.StandardCharsets;

import cpw.mods.fml.common.network.simpleimpl.IMessage;
import cpw.mods.fml.common.network.simpleimpl.IMessageHandler;
import cpw.mods.fml.common.network.simpleimpl.MessageContext;
import dev.immersiveportals.classic.client.ClientPortals;
import dev.immersiveportals.classic.client.render.SceneEffects;
import dev.immersiveportals.classic.core.math.Vec3D;
import io.netty.buffer.ByteBuf;

public class SceneEffectMessage implements IMessage {

    public record Emission(int dimension, Vec3D point, int event, int data, String name, int count, Vec3D spread,
        double speed) {

        public boolean valid() {
            if (!point.isFinite() || point.y() < 0
                || point.y() >= 256
                || Math.abs(point.x()) > 30000000
                || Math.abs(point.z()) > 30000000) return false;
            if (event != 0) return event >= 2000 && event <= 2006 && (event != 2005 || data >= 0 && data <= 1024);
            return name != null && !name.isEmpty()
                && name.length() <= 128
                && name.getBytes(StandardCharsets.UTF_8).length <= 128
                && count >= 0
                && count <= 1024
                && spread.isFinite()
                && Double.isFinite(speed);
        }

        public ColumnPos column() {
            return new ColumnPos(dimension, (int) Math.floor(point.x()) >> 4, (int) Math.floor(point.z()) >> 4);
        }
    }

    private int viewer;
    private Emission emission;

    public SceneEffectMessage() {}

    public SceneEffectMessage(int viewer, Emission emission) {
        this.viewer = viewer;
        this.emission = emission;
    }

    @Override
    public void toBytes(ByteBuf out) {
        var p = emission.point();
        out.writeInt(viewer)
            .writeInt(emission.dimension())
            .writeShort(emission.event());
        if (emission.event() != 0) {
            out.writeInt((int) p.x())
                .writeByte((int) p.y())
                .writeInt((int) p.z())
                .writeInt(emission.data());
            return;
        }
        byte[] name = emission.name()
            .getBytes(StandardCharsets.UTF_8);
        out.writeByte(name.length)
            .writeBytes(name)
            .writeShort(emission.count());
        out.writeDouble(p.x())
            .writeDouble(p.y())
            .writeDouble(p.z());
        var spread = emission.spread();
        out.writeDouble(spread.x())
            .writeDouble(spread.y())
            .writeDouble(spread.z())
            .writeDouble(emission.speed());
    }

    @Override
    public void fromBytes(ByteBuf in) {
        viewer = in.readInt();
        int dimension = in.readInt(), event = in.readUnsignedShort();
        if (event != 0) {
            var p = new Vec3D(in.readInt(), in.readUnsignedByte(), in.readInt());
            emission = new Emission(dimension, p, event, in.readInt(), null, 0, Vec3D.ZERO, 0);
        } else {
            int length = in.readUnsignedByte();
            if (length == 0 || length > 128) throw new IllegalArgumentException("Invalid particle name");
            byte[] name = new byte[length];
            in.readBytes(name);
            int count = in.readUnsignedShort();
            var p = new Vec3D(in.readDouble(), in.readDouble(), in.readDouble());
            var spread = new Vec3D(in.readDouble(), in.readDouble(), in.readDouble());
            emission = new Emission(
                dimension,
                p,
                0,
                0,
                new String(name, StandardCharsets.UTF_8),
                count,
                spread,
                in.readDouble());
        }
        if (!emission.valid() || in.isReadable()) throw new IllegalArgumentException("Invalid scene effect");
    }

    public static class Handler implements IMessageHandler<SceneEffectMessage, IMessage> {

        @Override
        public IMessage onMessage(SceneEffectMessage packet, MessageContext context) {
            ClientPortals.enqueue(context, () -> SceneEffects.receive(packet.viewer, packet.emission));
            return null;
        }
    }
}
