package dev.immersiveportals.classic.frameless;

import net.minecraft.nbt.NBTTagCompound;

import dev.immersiveportals.classic.core.geom.FramelessShape;
import io.netty.buffer.ByteBuf;

public record DoorSettings(int width, int height, int range, boolean pair, boolean border) {

    public static final DoorSettings ANCHOR = new DoorSettings(7, 6, 6, true, false);
    public static final DoorSettings LAUNCHER = new DoorSettings(3, 4, FramelessShape.LONG_RANGE, true, true);

    public DoorSettings {
        width = Math.max(3, Math.min(15, width));
        if ((width & 1) == 0) width--;
        height = Math.max(3, Math.min(12, height));
        if (range != FramelessShape.LONG_RANGE) range = Math.max(3, Math.min(12, range));
    }

    public DoorSettings step(int field, int delta) {
        return switch (field) {
            case 0 -> new DoorSettings(width + 2 * delta, height, range, pair, border);
            case 1 -> new DoorSettings(width, height + delta, range, pair, border);
            case 2 -> new DoorSettings(width, height, Math.min(12, range) + delta, pair, border);
            case 3 -> new DoorSettings(width, height, range, !pair, border);
            case 4 -> new DoorSettings(width, height, range, pair, !border);
            default -> this;
        };
    }

    public DoorSettings sizeOf(DoorSettings other) {
        return new DoorSettings(other.width, other.height, range, pair, border);
    }

    public DoorSettings forLauncher() {
        return LAUNCHER.sizeOf(this);
    }

    public int pack() {
        return width | height << 4 | range << 8 | (pair ? 1 << 15 : 0) | (border ? 1 << 16 : 0);
    }

    public static DoorSettings unpack(int bits) {
        return new DoorSettings(bits & 15, bits >> 4 & 15, bits >> 8 & 127, (bits & 32768) != 0, (bits & 65536) != 0);
    }

    public static DoorSettings read(NBTTagCompound tag, DoorSettings fallback) {
        return tag.hasKey("DoorSize") ? unpack(tag.getInteger("DoorSize")) : fallback;
    }

    public void write(NBTTagCompound tag) {
        tag.setInteger("DoorSize", pack());
    }

    public static DoorSettings read(ByteBuf data) {
        int value = data.readInt();
        var result = unpack(value);
        if (result.pack() != value) throw new IllegalArgumentException("Invalid door dimensions");
        return result;
    }

    public void write(ByteBuf data) {
        data.writeInt(pack());
    }
}
