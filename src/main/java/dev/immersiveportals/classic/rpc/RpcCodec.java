package dev.immersiveportals.classic.rpc;

import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.regex.Pattern;

import net.minecraft.util.ChunkCoordinates;
import net.minecraft.util.Vec3;

import com.google.common.primitives.Primitives;

import dev.immersiveportals.classic.core.math.Vec3D;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;

public class RpcCodec {

    public static final int MAX_PACKET = 16 * 1024;
    public static final int MAX_ARGUMENTS = 32;
    private static final int MAX_NAME = 128;
    private static final int MAX_STRING = 4096;
    private static final int MAX_BYTES = 8192;
    private static final Pattern NAME = Pattern.compile("[a-zA-Z0-9_$][a-zA-Z0-9_$.#:/-]*");

    private enum Kind {

        NULL(null),
        BOOLEAN(Boolean.class),
        BYTE(Byte.class),
        SHORT(Short.class),
        CHAR(Character.class),
        INT(Integer.class),
        LONG(Long.class),
        FLOAT(Float.class),
        DOUBLE(Double.class),
        STRING(String.class),
        ID(UUID.class),
        BYTES(byte[].class),
        BLOCK(ChunkCoordinates.class),
        VEC(Vec3.class),
        VECTOR(Vec3D.class),
        ENUM(Enum.class);

        private final Class<?> type;

        private Kind(Class<?> type) {
            this.type = type;
        }
    }

    private static final Kind[] KINDS = Kind.values();

    private RpcCodec() {}

    public static String name(String value) {
        if (value == null || value.length() > MAX_NAME
            || !NAME.matcher(value)
                .matches()) {
            throw new IllegalArgumentException("Invalid remote entry name");
        }
        return value.replace('#', '.');
    }

    private static Kind kind(Class<?> type) {
        if (type.isEnum()) return Kind.ENUM;
        Class<?> boxed = Primitives.wrap(type);
        for (Kind kind : KINDS) {
            if (kind.type == boxed && kind != Kind.ENUM) return kind;
        }
        throw new IllegalArgumentException("Unsupported remote parameter type " + type.getName());
    }

    public static void validateParameters(Class<?>[] parameters, int offset) {
        if (parameters.length - offset > MAX_ARGUMENTS)
            throw new IllegalArgumentException("Too many remote parameters");
        for (int i = offset; i < parameters.length; i++) kind(parameters[i]);
    }

    public static byte[] encode(String target, Object[] args) {
        Object[] values = args == null ? new Object[] { null } : args;
        if (values.length > MAX_ARGUMENTS) throw new IllegalArgumentException("Too many remote arguments");
        ByteBuf out = Unpooled.buffer(128, MAX_PACKET);
        try {
            writeText(out, name(target), MAX_NAME);
            out.writeByte(values.length);
            for (Object value : values) write(out, value);
            byte[] data = new byte[out.readableBytes()];
            out.readBytes(data);
            return data;
        } catch (IndexOutOfBoundsException ex) {
            throw new IllegalArgumentException("Remote call exceeds 16 KiB", ex);
        } finally {
            out.release();
        }
    }

    public static String readTarget(ByteBuf in) {
        return name(readText(in, MAX_NAME));
    }

    public static Object[] readArguments(ByteBuf in, Class<?>[] parameters, int offset) {
        int count = in.readUnsignedByte();
        if (count > MAX_ARGUMENTS || count + offset != parameters.length) {
            throw new IllegalArgumentException("Remote argument count mismatch");
        }
        Object[] args = new Object[parameters.length];
        for (int i = offset; i < args.length; i++) args[i] = read(in, parameters[i]);
        if (in.isReadable()) throw new IllegalArgumentException("Trailing remote arguments");
        return args;
    }

    private static void write(ByteBuf out, Object value) {
        if (value == null) {
            out.writeByte(Kind.NULL.ordinal());
            return;
        }
        Kind tag = value instanceof Enum<?> ? Kind.ENUM : kind(value.getClass());
        out.writeByte(tag.ordinal());
        switch (tag) {
            case BOOLEAN -> out.writeBoolean((boolean) value);
            case BYTE -> out.writeByte((byte) value);
            case SHORT -> out.writeShort((short) value);
            case CHAR -> out.writeChar((char) value);
            case INT -> out.writeInt((int) value);
            case LONG -> out.writeLong((long) value);
            case FLOAT -> out.writeFloat((float) finite((float) value));
            case DOUBLE -> out.writeDouble(finite((double) value));
            case STRING -> writeText(out, (String) value, MAX_STRING);
            case ENUM -> writeText(out, ((Enum<?>) value).name(), MAX_NAME);
            case ID -> {
                UUID id = (UUID) value;
                out.writeLong(id.getMostSignificantBits())
                    .writeLong(id.getLeastSignificantBits());
            }
            case BYTES -> writeBytes(out, (byte[]) value, MAX_BYTES);
            case BLOCK -> {
                ChunkCoordinates pos = (ChunkCoordinates) value;
                out.writeInt(pos.posX)
                    .writeInt(pos.posY)
                    .writeInt(pos.posZ);
            }
            case VEC -> {
                Vec3 pos = (Vec3) value;
                out.writeDouble(finite(pos.xCoord))
                    .writeDouble(finite(pos.yCoord))
                    .writeDouble(finite(pos.zCoord));
            }
            case VECTOR -> {
                Vec3D pos = (Vec3D) value;
                out.writeDouble(finite(pos.x()))
                    .writeDouble(finite(pos.y()))
                    .writeDouble(finite(pos.z()));
            }
            default -> throw new IllegalArgumentException("Unsupported value");
        }
    }

    private static Object read(ByteBuf in, Class<?> type) {
        int tag = in.readUnsignedByte();
        if (tag == Kind.NULL.ordinal() && !type.isPrimitive()) return null;
        Kind expected = kind(type);
        if (tag != expected.ordinal()) throw new IllegalArgumentException("Remote argument type mismatch");
        return switch (expected) {
            case BOOLEAN -> {
                int b = in.readUnsignedByte();
                if (b > 1) throw new IllegalArgumentException("Invalid boolean");
                yield b == 1;
            }
            case BYTE -> in.readByte();
            case SHORT -> in.readShort();
            case CHAR -> in.readChar();
            case INT -> in.readInt();
            case LONG -> in.readLong();
            case FLOAT -> (float) finite(in.readFloat());
            case DOUBLE -> finite(in.readDouble());
            case STRING -> readText(in, MAX_STRING);
            case ENUM -> {
                String constant = readText(in, MAX_NAME);
                for (Object option : type.getEnumConstants()) {
                    if (((Enum<?>) option).name()
                        .equals(constant)) yield option;
                }
                throw new IllegalArgumentException("Unknown enum constant");
            }
            case ID -> new UUID(in.readLong(), in.readLong());
            case BYTES -> {
                byte[] bytes = new byte[length(in, MAX_BYTES)];
                in.readBytes(bytes);
                yield bytes;
            }
            case BLOCK -> new ChunkCoordinates(in.readInt(), in.readInt(), in.readInt());
            case VEC -> Vec3
                .createVectorHelper(finite(in.readDouble()), finite(in.readDouble()), finite(in.readDouble()));
            case VECTOR -> new Vec3D(finite(in.readDouble()), finite(in.readDouble()), finite(in.readDouble()));
            default -> throw new IllegalArgumentException("Unsupported value");
        };
    }

    private static double finite(double value) {
        if (!Double.isFinite(value)) throw new IllegalArgumentException("Non-finite remote argument");
        return value;
    }

    private static void writeText(ByteBuf out, String text, int limit) {
        if (text.length() > limit) throw new IllegalArgumentException("Remote string too long");
        writeBytes(out, text.getBytes(StandardCharsets.UTF_8), limit);
    }

    private static void writeBytes(ByteBuf out, byte[] bytes, int limit) {
        if (bytes.length > limit) throw new IllegalArgumentException("Remote argument too long");
        out.writeShort(bytes.length)
            .writeBytes(bytes);
    }

    private static int length(ByteBuf in, int limit) {
        int length = in.readUnsignedShort();
        if (length > limit || length > in.readableBytes()) throw new IllegalArgumentException("Invalid remote length");
        return length;
    }

    private static String readText(ByteBuf in, int limit) {
        int size = length(in, limit);
        try {
            String result = StandardCharsets.UTF_8.newDecoder()
                .decode(in.nioBuffer(in.readerIndex(), size))
                .toString();
            in.skipBytes(size);
            return result;
        } catch (CharacterCodingException ex) {
            throw new IllegalArgumentException("Invalid UTF-8 argument", ex);
        }
    }
}
