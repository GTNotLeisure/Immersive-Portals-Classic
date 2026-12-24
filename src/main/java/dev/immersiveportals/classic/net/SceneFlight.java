package dev.immersiveportals.classic.net;

import java.util.function.Function;

import net.minecraft.entity.Entity;
import net.minecraft.entity.item.EntityEnderPearl;
import net.minecraft.entity.item.EntityExpBottle;
import net.minecraft.entity.projectile.EntityEgg;
import net.minecraft.entity.projectile.EntityFireball;
import net.minecraft.entity.projectile.EntityLargeFireball;
import net.minecraft.entity.projectile.EntityPotion;
import net.minecraft.entity.projectile.EntitySmallFireball;
import net.minecraft.entity.projectile.EntitySnowball;
import net.minecraft.entity.projectile.EntityWitherSkull;
import net.minecraft.world.World;

import dev.immersiveportals.classic.core.math.Vec3D;
import io.netty.buffer.ByteBuf;

public record SceneFlight(Model model, int variant, Vec3D acceleration) implements SceneMessage.Pose {

    public enum Model {

        SNOWBALL(EntitySnowball.class, EntitySnowball::new),
        EGG(EntityEgg.class, EntityEgg::new),
        PEARL(EntityEnderPearl.class, EntityEnderPearl::new),
        BOTTLE(EntityExpBottle.class, EntityExpBottle::new),
        POTION(EntityPotion.class, EntityPotion::new),
        FIREBALL(EntityLargeFireball.class, EntityLargeFireball::new),
        SMALL_FIREBALL(EntitySmallFireball.class, EntitySmallFireball::new),
        SKULL(EntityWitherSkull.class, EntityWitherSkull::new);

        private static final Model[] MODELS = values();
        private final Class<? extends Entity> type;
        private final Function<World, Entity> factory;

        private Model(Class<? extends Entity> type, Function<World, Entity> factory) {
            this.type = type;
            this.factory = factory;
        }

        private boolean accelerated() {
            return EntityFireball.class.isAssignableFrom(type);
        }

        public static Model of(Entity entity) {
            for (var model : MODELS) if (entity.getClass() == model.type) return model;
            return null;
        }
    }

    public SceneFlight {
        if (model == null || !acceleration.isFinite() || acceleration.maxAbsComponent() > Float.MAX_VALUE)
            throw new IllegalArgumentException("Invalid projectile pose");
    }

    public static SceneFlight of(Entity entity) {
        var model = Model.of(entity);
        if (model == null) return null;
        int variant = entity instanceof EntityPotion potion ? potion.getPotionDamage()
            : entity instanceof EntityWitherSkull skull && skull.isInvulnerable() ? 1 : 0;
        var acceleration = entity instanceof EntityFireball ball
            ? new Vec3D(ball.accelerationX, ball.accelerationY, ball.accelerationZ)
            : Vec3D.ZERO;
        if (!acceleration.isFinite() || acceleration.maxAbsComponent() > Float.MAX_VALUE) return null;
        return new SceneFlight(model, variant, acceleration);
    }

    public Entity make(World world) {
        return model.factory.apply(world);
    }

    public boolean matches(Entity entity) {
        return entity.getClass() == model.type;
    }

    public void apply(Entity entity) {
        if (!matches(entity)) return;
        if (entity instanceof EntityPotion potion) potion.setPotionDamage(variant);
        if (entity instanceof EntityWitherSkull skull) skull.setInvulnerable(variant != 0);
        if (entity instanceof EntityFireball ball) {
            ball.accelerationX = acceleration.x();
            ball.accelerationY = acceleration.y();
            ball.accelerationZ = acceleration.z();
        }
    }

    public void write(ByteBuf out) {
        out.writeByte(model.ordinal());
        if (model == Model.POTION) out.writeInt(variant);
        if (model == Model.SKULL) out.writeBoolean(variant != 0);
        if (model.accelerated()) out.writeFloat((float) acceleration.x())
            .writeFloat((float) acceleration.y())
            .writeFloat((float) acceleration.z());
    }

    public static SceneFlight read(ByteBuf in) {
        int kind = in.readUnsignedByte();
        if (kind >= Model.MODELS.length) throw new IllegalArgumentException("Invalid projectile model");
        var model = Model.MODELS[kind];
        int variant = model == Model.POTION ? in.readInt() : model == Model.SKULL && in.readBoolean() ? 1 : 0;
        var acceleration = model.accelerated() ? new Vec3D(in.readFloat(), in.readFloat(), in.readFloat()) : Vec3D.ZERO;
        return new SceneFlight(model, variant, acceleration);
    }
}
