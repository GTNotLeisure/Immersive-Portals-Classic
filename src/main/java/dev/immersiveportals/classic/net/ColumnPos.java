package dev.immersiveportals.classic.net;

import dev.immersiveportals.classic.core.plan.LoadPlan;
import io.netty.buffer.ByteBuf;

public record ColumnPos(int dimension, int x, int z) {

    public ColumnPos(int dimension, long key) {
        this(dimension, LoadPlan.keyX(key), LoadPlan.keyZ(key));
    }

    public long key() {
        return LoadPlan.key(x, z);
    }

    public void write(ByteBuf out) {
        out.writeInt(dimension)
            .writeInt(x)
            .writeInt(z);
    }

    public static ColumnPos read(ByteBuf in) {
        return new ColumnPos(in.readInt(), in.readInt(), in.readInt());
    }
}
