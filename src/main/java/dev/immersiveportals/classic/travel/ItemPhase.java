package dev.immersiveportals.classic.travel;

import net.minecraft.entity.item.EntityItem;
import net.minecraft.item.Item;

import dev.immersiveportals.classic.compat.CollectibleItems;
import io.netty.buffer.ByteBuf;

public record ItemPhase(int dimension, int entityId, int item, int damage, int age, float hoverStart) {

    public interface Holder {

        public boolean ipclassic$phaseKnown();

        public void ipclassic$setPhaseKnown(boolean known);

        public float ipclassic$bobOffset();

        public void ipclassic$setBobOffset(float offset);
    }

    public static float bobAngle(EntityItem item, float radians) {
        return item instanceof Holder holder ? radians + holder.ipclassic$bobOffset() : radians;
    }

    public static ItemPhase of(EntityItem entity) {
        var stack = CollectibleItems.stack(entity);
        if (stack == null || stack.stackSize <= 0 || !Float.isFinite(entity.hoverStart)) return null;
        int item = Item.getIdFromItem(stack.getItem());
        if (item < 0 || entity.getEntityId() < 0) return null;
        return new ItemPhase(
            entity.dimension,
            entity.getEntityId(),
            item,
            stack.getItemDamage(),
            entity.age,
            entity.hoverStart);
    }

    public void write(ByteBuf out) {
        out.writeInt(dimension)
            .writeInt(entityId)
            .writeInt(item)
            .writeInt(damage)
            .writeInt(age)
            .writeFloat(hoverStart);
    }

    public static ItemPhase read(ByteBuf in) {
        if (in.readableBytes() != 24) throw new IllegalArgumentException("Invalid item phase length");
        var phase = new ItemPhase(in.readInt(), in.readInt(), in.readInt(), in.readInt(), in.readInt(), in.readFloat());
        if (phase.entityId() < 0 || phase.item() < 0 || !Float.isFinite(phase.hoverStart()))
            throw new IllegalArgumentException("Invalid item phase");
        return phase;
    }
}
