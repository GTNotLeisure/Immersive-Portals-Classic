package dev.immersiveportals.classic.net;

import java.nio.charset.StandardCharsets;

import cpw.mods.fml.common.network.simpleimpl.IMessage;
import cpw.mods.fml.common.network.simpleimpl.IMessageHandler;
import cpw.mods.fml.common.network.simpleimpl.MessageContext;
import dev.immersiveportals.classic.client.ClientPortals;
import dev.immersiveportals.classic.client.render.SceneEffects;
import dev.immersiveportals.classic.core.math.Vec3D;
import io.netty.buffer.ByteBuf;

public class SceneSoundMessage implements IMessage {

    private static final int MAX_NAME = 256;
    private int viewer;
    private Sound sound;

    public record Sound(int dimension, Vec3D center, String name, float volume, float pitch) {

        public double radius() {
            return Math.min(128, nativeRadius());
        }

        public double nativeRadius() {
            return 16.0 * Math.max(1, volume);
        }

        public boolean valid() {
            if (name == null || name.isEmpty()
                || name.length() > MAX_NAME
                || !center.isFinite()
                || Math.abs(center.x()) >= 30000000
                || Math.abs(center.z()) >= 30000000
                || center.y() < 0
                || center.y() >= 256
                || !Float.isFinite(volume)
                || volume <= 0
                || !Float.isFinite(pitch)
                || pitch < 0
                || name.getBytes(StandardCharsets.UTF_8).length > MAX_NAME) return false;
            String key = name.startsWith("minecraft:") ? name.substring(10) : name;
            return !key.equals("random.explode") && !key.equals("portal.travel")
                && !key.equals("portal.trigger")
                && !key.equals("portal.portal");
        }
    }

    public SceneSoundMessage() {}

    public SceneSoundMessage(int viewer, Sound sound) {
        this.viewer = viewer;
        this.sound = sound;
    }

    @Override
    public void fromBytes(ByteBuf in) {
        viewer = in.readInt();
        int dim = in.readInt();
        var center = new Vec3D(in.readDouble(), in.readDouble(), in.readDouble());
        float volume = in.readFloat(), pitch = in.readFloat();
        if (in.readableBytes() < 1 || in.readableBytes() > MAX_NAME)
            throw new IllegalArgumentException("Invalid portal sound name");
        String name = in.toString(in.readerIndex(), in.readableBytes(), StandardCharsets.UTF_8);
        in.skipBytes(in.readableBytes());
        sound = new Sound(dim, center, name, volume, pitch);
        if (!sound.valid()) throw new IllegalArgumentException("Invalid portal sound");
    }

    @Override
    public void toBytes(ByteBuf out) {
        var p = sound.center();
        out.writeInt(viewer)
            .writeInt(sound.dimension())
            .writeDouble(p.x())
            .writeDouble(p.y())
            .writeDouble(p.z())
            .writeFloat(sound.volume())
            .writeFloat(sound.pitch())
            .writeBytes(
                sound.name()
                    .getBytes(StandardCharsets.UTF_8));
    }

    public static class Handler implements IMessageHandler<SceneSoundMessage, IMessage> {

        @Override
        public IMessage onMessage(SceneSoundMessage message, MessageContext context) {
            ClientPortals.enqueue(context, () -> SceneEffects.receive(message.viewer, message.sound));
            return null;
        }
    }
}
