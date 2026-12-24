package dev.immersiveportals.classic.travel;

import java.util.UUID;

import cpw.mods.fml.common.network.simpleimpl.IMessage;
import cpw.mods.fml.common.network.simpleimpl.IMessageHandler;
import cpw.mods.fml.common.network.simpleimpl.MessageContext;
import dev.immersiveportals.classic.config.PortalConfig;
import dev.immersiveportals.classic.core.math.Quat;
import dev.immersiveportals.classic.core.math.Vec3D;
import dev.immersiveportals.classic.core.portal.PortalFlags;
import dev.immersiveportals.classic.core.portal.PortalSnapshot;
import io.netty.buffer.ByteBuf;

public class TravelMessage implements IMessage {

    public interface Receiver {

        public void ipclassic$prepareTravel(TravelMessage message);

        public TravelMessage ipclassic$portalRespawn();

        public default boolean ipclassic$seamlessRespawn() {
            var message = ipclassic$portalRespawn();
            return message != null && message.seamless();
        }
    }

    private int source;
    private int destination;
    private boolean seamless;
    private boolean boundary;
    private int stoppedAxes;
    private int gravityAge;
    private UUID face;
    private Vec3D position;
    private Vec3D velocity;
    private Quat rotation;
    private double scale;
    private Quat gravity;
    private float yaw;
    private float pitch;
    private float roll;
    private float fallDistance;
    private int window;
    private int widgetSession;

    public TravelMessage() {}

    public TravelMessage(int source, int destination, PortalSnapshot portal, PortalMotion arrival) {
        this(source, destination, portal, arrival, 0, 0);
    }

    protected TravelMessage(int source, int destination, PortalSnapshot portal, PortalMotion arrival, int window,
        int widgetSession) {
        this.source = source;
        this.destination = destination;
        this.seamless = PortalConfig.seamlessTravel;
        this.boundary = arrival.boundary();
        this.stoppedAxes = arrival.stoppedAxes();
        this.gravityAge = arrival.gravityAge();
        this.face = portal == null ? null : portal.id();
        this.position = arrival.position();
        this.velocity = arrival.velocity();
        this.rotation = portal == null ? Quat.IDENTITY
            : portal.warp()
                .rotationPart(
                    portal.frame()
                        .normal());
        this.scale = portal != null && portal.hasFlag(PortalFlags.SCALES_ENTITIES) ? portal.warp()
            .scale() : 1;
        this.gravity = arrival.gravity();
        this.yaw = arrival.yaw();
        this.pitch = arrival.pitch();
        this.roll = arrival.roll();
        this.fallDistance = arrival.fallDistance();
        this.window = window;
        this.widgetSession = widgetSession;
    }

    @Override
    public void fromBytes(ByteBuf buf) {
        source = buf.readInt();
        destination = buf.readInt();
        seamless = buf.readBoolean();
        int flags = buf.readUnsignedByte();
        boundary = (flags & 1) != 0;
        stoppedAxes = (flags >>> 1) & 7;
        gravityAge = flags >>> 5;
        face = (flags & 16) != 0 ? new UUID(buf.readLong(), buf.readLong()) : null;
        position = new Vec3D(buf.readDouble(), buf.readDouble(), buf.readDouble());
        velocity = new Vec3D(buf.readDouble(), buf.readDouble(), buf.readDouble());
        rotation = readRotation(buf);
        scale = buf.readDouble();
        gravity = readRotation(buf);
        yaw = buf.readFloat();
        pitch = buf.readFloat();
        roll = buf.readFloat();
        fallDistance = buf.readFloat();
        window = buf.isReadable() ? buf.readByte() : 0;
        widgetSession = window != 0 && buf.readableBytes() == Integer.BYTES ? buf.readInt() : 0;
        if (buf.isReadable() || window != 0 && (face == null || !seamless || window == Byte.MIN_VALUE)
            || !position.isFinite()
            || !velocity.isFinite()
            || !Double.isFinite(scale)
            || scale <= 0
            || !Float.isFinite(yaw)
            || !Float.isFinite(pitch)
            || !Float.isFinite(roll)
            || !Float.isFinite(fallDistance)) {
            throw new IllegalArgumentException("Invalid portal arrival");
        }
    }

    @Override
    public void toBytes(ByteBuf buf) {
        buf.writeInt(source)
            .writeInt(destination)
            .writeBoolean(seamless)
            .writeByte((boundary ? 1 : 0) | (stoppedAxes << 1) | (face == null ? 0 : 16) | (gravityAge << 5));
        if (face != null) buf.writeLong(face.getMostSignificantBits())
            .writeLong(face.getLeastSignificantBits());
        buf.writeDouble(position.x())
            .writeDouble(position.y())
            .writeDouble(position.z());
        buf.writeDouble(velocity.x())
            .writeDouble(velocity.y())
            .writeDouble(velocity.z());
        writeRotation(buf, rotation);
        buf.writeDouble(scale);
        writeRotation(buf, gravity);
        buf.writeFloat(yaw)
            .writeFloat(pitch)
            .writeFloat(roll)
            .writeFloat(fallDistance);
        if (window != 0) buf.writeByte(window);
        if (widgetSession != 0) buf.writeInt(widgetSession);
    }

    public int window() {
        return Math.abs(window);
    }

    public int widgetSession() {
        return widgetSession;
    }

    public boolean approachesMenu() {
        return window > 0;
    }

    private static void writeRotation(ByteBuf buf, Quat q) {
        buf.writeDouble(q.w())
            .writeDouble(q.x())
            .writeDouble(q.y())
            .writeDouble(q.z());
    }

    private static Quat readRotation(ByteBuf buf) {
        var rotation = new Quat(buf.readDouble(), buf.readDouble(), buf.readDouble(), buf.readDouble());
        if (!Double.isFinite(rotation.normSquared()) || rotation.normSquared() < 1.0e-12) {
            throw new IllegalArgumentException("Invalid portal rotation");
        }
        return rotation.normalized();
    }

    public int source() {
        return source;
    }

    public int destination() {
        return destination;
    }

    public UUID face() {
        return face;
    }

    public boolean seamless() {
        return seamless && PortalConfig.seamlessTravel;
    }

    public boolean boundary() {
        return boundary;
    }

    public Vec3D position() {
        return position;
    }

    public Quat rotation() {
        return rotation;
    }

    public PortalMotion initialView(double eyeHeight) {
        return new PortalMotion(
            position.add(0, eyeHeight, 0),
            Vec3D.ZERO,
            yaw,
            pitch,
            fallDistance,
            gravity,
            roll,
            boundary,
            stoppedAxes,
            gravityAge);
    }

    public PortalMotion clientArrival(Vec3D localMotion, Vec3D localPosition, float yaw, float pitch) {
        // C03 only carries position. Keep the client's actual post-friction motion when available.
        Vec3D transformed = rotation.rotate(localMotion)
            .mul(scale);
        if (!transformed.isFinite() || transformed.lengthSquared() < 1.0e-12) {
            transformed = velocity;
        } else if (boundary) {
            // A floor or ceiling can stop Y. An axial wall can also zero X or Z while the other axes keep moving.
            // Restore stopped axes in the entry frame and keep the client's remaining post-friction motion.
            var incoming = rotation.conjugate()
                .rotate(velocity);
            transformed = rotation.rotate(
                new Vec3D(
                    Math.abs(localMotion.x()) < 1.0e-9 ? incoming.x() : localMotion.x() * scale,
                    incoming.y(),
                    Math.abs(localMotion.z()) < 1.0e-9 ? incoming.z() : localMotion.z() * scale));
        }
        return new PortalMotion(
            localPosition,
            PortalMotion.limit(PortalMotion.clearAxes(transformed, stoppedAxes), PortalMotion.MAX_PLAYER_SPEED),
            yaw,
            pitch,
            fallDistance,
            gravity,
            roll,
            boundary,
            stoppedAxes,
            gravityAge);
    }

    public static class Handler implements IMessageHandler<TravelMessage, IMessage> {

        @Override
        public IMessage onMessage(TravelMessage message, MessageContext context) {
            if (context.netHandler instanceof Receiver receiver) {
                receiver.ipclassic$prepareTravel(message);
            }
            return null;
        }
    }
}
