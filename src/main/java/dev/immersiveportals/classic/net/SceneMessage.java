package dev.immersiveportals.classic.net;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Predicate;

import net.minecraft.block.Block;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityList;
import net.minecraft.entity.EntityLiving;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.effect.EntityLightningBolt;
import net.minecraft.entity.item.EntityBoat;
import net.minecraft.entity.item.EntityFallingBlock;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.entity.item.EntityMinecart;
import net.minecraft.entity.item.EntityTNTPrimed;
import net.minecraft.entity.item.EntityXPOrb;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.projectile.EntityArrow;
import net.minecraft.entity.projectile.EntityFireball;
import net.minecraft.entity.projectile.EntityThrowable;
import net.minecraft.item.Item;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;

import cpw.mods.fml.common.network.ByteBufUtils;
import cpw.mods.fml.common.network.simpleimpl.IMessage;
import cpw.mods.fml.common.network.simpleimpl.IMessageHandler;
import cpw.mods.fml.common.network.simpleimpl.MessageContext;
import dev.immersiveportals.classic.ImmersivePortals;
import dev.immersiveportals.classic.client.ClientPortals;
import dev.immersiveportals.classic.compat.CollectibleItems;
import dev.immersiveportals.classic.compat.EfrBoats;
import dev.immersiveportals.classic.core.math.Vec3D;
import dev.immersiveportals.classic.mixins.early.AccessorPortalWeather;
import io.netty.buffer.ByteBuf;

public class SceneMessage implements IMessage {

    public static final int LIMIT = 128;
    public static final int INTERVAL = 4;
    public static final int ARRIVAL_SCENES = 2;
    private static final int MAX_TYPE_LENGTH = 128;

    public interface Pose {
    }

    public record Drop(int item, int damage, int count, int age, float hoverStart) implements Pose {}

    public record Arrow(int shake, boolean critical) implements Pose {}

    public record Registered(int age, float motionX, float motionY, float motionZ) implements Pose {

        public Registered(Entity entity) {
            this(entity.ticksExisted, (float) entity.motionX, (float) entity.motionY, (float) entity.motionZ);
        }
    }

    public record Orb(int value, int color) implements Pose {}

    public record Fuse(int ticks) implements Pose {}

    public record Falling(int block, int metadata, int ticks) implements Pose {}

    public record Vehicle(int kind, String material) implements Pose {

        private static final List<String> TYPES = List.of(
            "Boat",
            "MinecartRideable",
            "MinecartChest",
            "MinecartFurnace",
            "MinecartTNT",
            "MinecartSpawner",
            "MinecartHopper",
            "MinecartCommandBlock",
            "etfuturum.new_boat",
            "etfuturum.chest_boat");

        public Vehicle {
            if (kind < 0 || kind >= TYPES.size() || material.length() > MAX_TYPE_LENGTH)
                throw new IllegalArgumentException("Invalid vehicle kind");
        }

        public String type() {
            return TYPES.get(kind);
        }
    }

    public record Living(float head, float body, boolean sneaking, boolean child, boolean grounded, boolean swinging,
        float swing, int hurt, int death, float health, float maxHealth, int vehicle, int holder) implements Pose {

        private static Living of(EntityLivingBase entity) {
            var mount = entity.ridingEntity;
            if (mount != null && EfrBoats.available() && EfrBoats.seat(mount)) mount = EfrBoats.hull(mount);
            var leash = entity instanceof EntityLiving mob ? mob.getLeashedToEntity() : null;
            return new Living(
                entity.rotationYawHead,
                entity.renderYawOffset,
                entity.isSneaking(),
                entity.isChild(),
                entity.onGround,
                entity.isSwingInProgress,
                entity.swingProgress,
                entity.hurtTime,
                entity.deathTime,
                entity.getHealth(),
                entity.getMaxHealth(),
                mount == null ? -1 : mount.getEntityId(),
                leash == null ? -1 : leash.getEntityId());
        }

        private static boolean displayed(List<Actor> scene, int id) {
            if (id < 0) return false;
            for (var actor : scene) if (actor.id() == id) return true;
            return false;
        }

        private void write(ByteBuf out, List<Actor> scene) {
            int flags = (sneaking ? 1 : 0) | (child ? 2 : 0) | (grounded ? 4 : 0) | (swinging ? 8 : 0);
            if (displayed(scene, vehicle)) flags |= 16;
            if (displayed(scene, holder)) flags |= 32;
            out.writeFloat(head)
                .writeFloat(body)
                .writeByte(flags)
                .writeByte(Math.max(0, Math.min(255, Math.round(swing * 255))))
                .writeByte(Math.max(0, Math.min(255, hurt)))
                .writeByte(Math.max(0, Math.min(255, death)))
                .writeFloat(health)
                .writeFloat(maxHealth);
            if ((flags & 16) != 0) out.writeInt(vehicle);
            if ((flags & 32) != 0) out.writeInt(holder);
        }

        private static Living read(ByteBuf in) {
            float head = in.readFloat();
            float body = in.readFloat();
            int flags = in.readUnsignedByte();
            return new Living(
                head,
                body,
                (flags & 1) != 0,
                (flags & 2) != 0,
                (flags & 4) != 0,
                (flags & 8) != 0,
                in.readUnsignedByte() / 255.0F,
                in.readUnsignedByte(),
                in.readUnsignedByte(),
                in.readFloat(),
                in.readFloat(),
                (flags & 16) == 0 ? -1 : in.readInt(),
                (flags & 32) == 0 ? -1 : in.readInt());
        }
    }

    public record Actor(int id, int dimension, String type, UUID player, Pose pose, double x, double y, double z,
        float yaw, float pitch) {

        private static final int MOB = 0;
        private static final int PLAYER = 1;
        private static final int ITEM = 2;
        private static final int ARROW = 3;
        private static final int ORB = 4;
        private static final int VEHICLE = 5;
        private static final int FLIGHT = 6;
        private static final int FALLING = 7;
        private static final int REGISTERED = 8;
        private static final int NAMED = 128;

        private static String nativeName(Entity entity, String fallback) {
            var name = EntityList.getEntityString(entity);
            return name != null && !name.isEmpty()
                && name.length() <= MAX_TYPE_LENGTH
                && EntityList.stringToClassMapping.get(name) == entity.getClass() ? name : fallback;
        }

        public boolean matchesType(Entity entity) {
            String fallback = pose instanceof Drop ? "Item" : pose instanceof Arrow ? "Arrow" : null;
            return type.equals(nativeName(entity, fallback));
        }

        private static final Set<Class<?>> UNSUPPORTED = ConcurrentHashMap.newKeySet();

        public static Actor of(Entity entity) {
            return describe(entity, false);
        }

        public static Actor visible(Entity entity) {
            return describe(entity, true);
        }

        private static Actor describe(Entity entity, boolean checkVisibility) {
            try {
                return checkVisibility && entity.isInvisible() ? null : capture(entity);
            } catch (RuntimeException | LinkageError failure) {
                if (UNSUPPORTED.add(entity.getClass())) ImmersivePortals.LOG.warn(
                    "Unable to sample portal actor {}",
                    entity.getClass()
                        .getName(),
                    failure);
                return null;
            }
        }

        private static Actor capture(Entity entity) {
            String type;
            UUID uuid = null;
            Pose pose;
            if (entity instanceof EntityPlayer player) {
                type = player.getGameProfile()
                    .getName();
                uuid = player.getUniqueID();
                pose = Living.of(player);
            } else if (entity instanceof EntityItem dropped) {
                var stack = CollectibleItems.stack(dropped);
                if (stack == null || stack.stackSize <= 0) return null;
                pose = new Drop(
                    Item.getIdFromItem(stack.getItem()),
                    stack.getItemDamage(),
                    stack.stackSize,
                    dropped.age,
                    dropped.hoverStart);
                type = nativeName(entity, "Item");
            } else if (entity instanceof EntityArrow projectile) {
                pose = new Arrow(projectile.arrowShake, projectile.getIsCritical());
                type = nativeName(entity, "Arrow");
            } else if (entity instanceof EntityXPOrb orb) {
                pose = new Orb(orb.xpValue, orb.xpColor);
                type = "XPOrb";
            } else if (entity.getClass() == EntityTNTPrimed.class) {
                pose = new Fuse(Math.max(0, ((EntityTNTPrimed) entity).fuse));
                type = "PrimedTnt";
            } else if (entity instanceof EntityThrowable || entity instanceof EntityFireball) {
                var flight = SceneFlight.of(entity);
                if (flight == null) {
                    type = nativeName(entity, null);
                    pose = new Registered(entity);
                } else {
                    pose = flight;
                    type = flight.model()
                        .name();
                }
            } else if (entity.getClass() == EntityFallingBlock.class) {
                var falling = (EntityFallingBlock) entity;
                var block = falling.func_145805_f();
                if (block == null || falling.field_145810_d != null || block.hasTileEntity(falling.field_145814_a))
                    return null;
                pose = new Falling(Block.getIdFromBlock(block), falling.field_145814_a, falling.field_145812_b);
                type = "FallingSand";
            } else if (entity instanceof EntityLivingBase living) {
                type = EntityList.getEntityString(entity);
                pose = Living.of(living);
            } else if (entity instanceof EntityBoat || entity instanceof EntityMinecart
                || EfrBoats.available() && EfrBoats.boat(entity)) {
                    type = EntityList.getEntityString(entity);
                    int kind = type == null ? -1 : Vehicle.TYPES.indexOf(type);
                    if (EfrBoats.unsupported(type)) return null;
                    String material = EfrBoats.available() && EfrBoats.boat(entity) ? EfrBoats.material(entity) : "";
                    if (material.length() > MAX_TYPE_LENGTH) return null;
                    pose = kind < 0 ? new Registered(entity) : new Vehicle(kind, material);
                } else {
                    if (EfrBoats.available() && EfrBoats.seat(entity)) return null;
                    type = nativeName(entity, null);
                    pose = new Registered(entity);
                }
            var actor = new Actor(
                entity.getEntityId(),
                entity.dimension,
                type,
                uuid,
                pose,
                entity.posX,
                entity.posY,
                entity.posZ,
                entity.rotationYaw,
                entity.rotationPitch);
            return actor.valid() ? actor : null;
        }

        private boolean valid() {
            if (type == null || type.isEmpty()
                || type.length() > MAX_TYPE_LENGTH
                || !Double.isFinite(x)
                || !Double.isFinite(y)
                || !Double.isFinite(z)
                || !Float.isFinite(yaw)
                || !Float.isFinite(pitch)) {
                return false;
            }
            if (pose instanceof Registered entity)
                return Float.isFinite(entity.motionX()) && Float.isFinite(entity.motionY())
                    && Float.isFinite(entity.motionZ());
            if (pose instanceof Living living) {
                return Float.isFinite(living.head()) && Float.isFinite(living.body())
                    && Float.isFinite(living.swing())
                    && Float.isFinite(living.health())
                    && Float.isFinite(living.maxHealth())
                    && living.maxHealth() > 0;
            }
            if (pose instanceof Drop drop) {
                return drop.item() >= 0 && drop.count() > 0 && Float.isFinite(drop.hoverStart());
            }
            if (pose instanceof SceneFlight flight) return flight.model()
                .name()
                .equals(type);
            if (pose instanceof Falling falling)
                return falling.block() > 0 && falling.metadata() >= 0 && falling.ticks() >= 0;
            return pose instanceof Arrow || pose instanceof Orb
                || pose instanceof Fuse fuse && fuse.ticks() >= 0
                || pose instanceof Vehicle vehicle && vehicle.type()
                    .equals(type);
        }

        public void write(ByteBuf out) {
            write(out, List.of());
        }

        public void write(ByteBuf out, List<Actor> scene) {
            out.writeInt(id)
                .writeDouble(x)
                .writeDouble(y)
                .writeDouble(z)
                .writeFloat(yaw)
                .writeFloat(pitch);
            if (pose instanceof Registered entity) {
                out.writeByte(REGISTERED);
                ByteBufUtils.writeUTF8String(out, type);
                out.writeInt(entity.age())
                    .writeFloat(entity.motionX())
                    .writeFloat(entity.motionY())
                    .writeFloat(entity.motionZ());
            } else if (pose instanceof Drop drop) {
                writeKind(out, ITEM, "Item");
                out.writeInt(drop.item())
                    .writeInt(drop.damage())
                    .writeInt(drop.count())
                    .writeInt(drop.age())
                    .writeFloat(drop.hoverStart());
            } else if (pose instanceof Arrow arrow) {
                writeKind(out, ARROW, "Arrow");
                out.writeInt(arrow.shake())
                    .writeBoolean(arrow.critical());
            } else if (pose instanceof Orb orb) {
                out.writeByte(ORB)
                    .writeInt(orb.value())
                    .writeInt(orb.color());
            } else if (pose instanceof SceneFlight flight) {
                out.writeByte(FLIGHT);
                flight.write(out);
            } else if (pose instanceof Falling falling) {
                out.writeByte(FALLING)
                    .writeInt(falling.block())
                    .writeInt(falling.metadata())
                    .writeInt(falling.ticks());
            } else if (pose instanceof Vehicle vehicle) {
                out.writeByte(VEHICLE)
                    .writeByte(vehicle.kind());
                ByteBufUtils.writeUTF8String(out, vehicle.material());
            } else {
                out.writeByte(player == null ? MOB : PLAYER);
                ByteBufUtils.writeUTF8String(out, type);
                if (player != null) out.writeLong(player.getMostSignificantBits())
                    .writeLong(player.getLeastSignificantBits());
                // Keep the existing named actor layout. Older clients skip non-living types they cannot render.
                if (pose instanceof Fuse fuse) {
                    // A float loses low bits above 2^24. Store those bits in the unused hurt byte.
                    int low = fuse.ticks() > 1 << 24 ? fuse.ticks() & 255 : 0;
                    new Living(0, 0, false, false, false, false, 0, low, 0, fuse.ticks() - low, 80, -1, -1)
                        .write(out, scene);
                } else((Living) pose).write(out, scene);
            }
        }

        private void writeKind(ByteBuf out, int kind, String vanilla) {
            if (type.equals(vanilla)) out.writeByte(kind);
            else {
                out.writeByte(kind | NAMED);
                ByteBufUtils.writeUTF8String(out, type);
            }
        }

        public static Actor read(ByteBuf in, int dimension) {
            int id = in.readInt();
            double x = in.readDouble();
            double y = in.readDouble();
            double z = in.readDouble();
            float yaw = in.readFloat();
            float pitch = in.readFloat();
            int kind = in.readUnsignedByte();
            boolean named = (kind & NAMED) != 0;
            kind &= ~NAMED;
            if (named && kind != ITEM && kind != ARROW) throw new IllegalArgumentException("Invalid actor name flag");
            String type;
            UUID player = null;
            Pose pose;
            switch (kind) {
                case REGISTERED -> {
                    type = ByteBufUtils.readUTF8String(in);
                    pose = new Registered(in.readInt(), in.readFloat(), in.readFloat(), in.readFloat());
                }
                case ITEM -> {
                    type = named ? ByteBufUtils.readUTF8String(in) : "Item";
                    pose = new Drop(in.readInt(), in.readInt(), in.readInt(), in.readInt(), in.readFloat());
                }
                case ARROW -> {
                    type = named ? ByteBufUtils.readUTF8String(in) : "Arrow";
                    pose = new Arrow(in.readInt(), in.readBoolean());
                }
                case ORB -> {
                    type = "XPOrb";
                    pose = new Orb(in.readInt(), in.readInt());
                }
                case FLIGHT -> {
                    var flight = SceneFlight.read(in);
                    type = flight.model()
                        .name();
                    pose = flight;
                }
                case FALLING -> {
                    type = "FallingSand";
                    pose = new Falling(in.readInt(), in.readInt(), in.readInt());
                }
                case VEHICLE -> {
                    var vehicle = new Vehicle(in.readUnsignedByte(), ByteBufUtils.readUTF8String(in));
                    type = vehicle.type();
                    pose = vehicle;
                }
                case MOB, PLAYER -> {
                    type = ByteBufUtils.readUTF8String(in);
                    if (kind == PLAYER) player = new UUID(in.readLong(), in.readLong());
                    var state = Living.read(in);
                    if (kind == MOB && "PrimedTnt".equals(type)) {
                        double ticks = (double) state.health() + state.hurt();
                        if (!(ticks >= 0 && ticks <= Integer.MAX_VALUE) || ticks != Math.rint(ticks))
                            throw new IllegalArgumentException("Invalid TNT fuse");
                        pose = new Fuse((int) ticks);
                    } else pose = state;
                }
                default -> throw new IllegalArgumentException("Invalid actor kind");
            }
            var actor = new Actor(id, dimension, type, player, pose, x, y, z, yaw, pitch);
            if (!actor.valid()) throw new IllegalArgumentException("Invalid actor pose");
            return actor;
        }
    }

    public record Atmosphere(String name, boolean sky, long time, long ticks, float angle, int moon, float rain,
        int skyDarkening, float[] levels, float thunder, Vec3D lightning) {

        private static final int THUNDER = 0x40;
        private static final int LIGHTNING = 0x80;

        public Atmosphere(String name, boolean sky, long time, long ticks, float angle, int moon, float rain,
            int skyDarkening, float[] levels) {
            this(name, sky, time, ticks, angle, moon, rain, skyDarkening, levels, 0, null);
        }

        public Atmosphere {
            if (name.length() > MAX_TYPE_LENGTH || !Float.isFinite(angle) || !Float.isFinite(rain)) {
                throw new IllegalArgumentException("Invalid portal atmosphere");
            }
            if (levels.length != 16 || skyDarkening < 0 || skyDarkening > 15)
                throw new IllegalArgumentException("Invalid portal light table");
            if (!(thunder >= 0 && thunder <= 1) || lightning != null && !validBolt(lightning))
                throw new IllegalArgumentException("Invalid portal storm");
            levels = levels.clone();
            for (float light : levels) {
                if (!Float.isFinite(light)) throw new IllegalArgumentException("Non-finite portal brightness");
            }
        }

        @Override
        public float[] levels() {
            return levels.clone();
        }

        public float brightness(int level) {
            return levels[level];
        }

        public static float defaultBrightness(int dimension, int level) {
            float light = level / 15.0f;
            float ambient = dimension == -1 ? 0.1f : 0;
            return ambient + (1 - ambient) * light / (4 - 3 * light);
        }

        public static Atmosphere of(WorldServer world) {
            return of(world, column -> true);
        }

        public static Atmosphere of(World world) {
            return of(world, column -> true);
        }

        private static Atmosphere of(World world, Predicate<ColumnPos> watches) {
            String name = world.provider.getDimensionName();
            float thunder = world instanceof AccessorPortalWeather weather ? weather.ipclassic$thunderStrength()
                : world.isThundering() ? 1 : 0;
            return new Atmosphere(
                name == null || name.length() > MAX_TYPE_LENGTH ? "" : name,
                !world.provider.hasNoSky,
                world.getWorldTime(),
                world.getTotalWorldTime(),
                world.getCelestialAngle(1),
                world.provider.getMoonPhase(
                    world.getWorldInfo()
                        .getWorldTime()),
                world.getRainStrength(1),
                Math.max(0, Math.min(15, world.skylightSubtracted)),
                world.provider.lightBrightnessTable,
                Float.isFinite(thunder) ? Math.min(1, Math.max(0, thunder)) : 0,
                visibleBolt(world, watches));
        }

        private static boolean validBolt(Vec3D point) {
            return point.isFinite() && point.maxAbsComponent() <= 30_000_000;
        }

        private static Vec3D visibleBolt(World world, Predicate<ColumnPos> watches) {
            for (var effect : world.weatherEffects) {
                if (!(effect instanceof EntityLightningBolt bolt) || bolt.isDead) continue;
                var point = new Vec3D(bolt.posX, bolt.posY, bolt.posZ);
                if (validBolt(point) && watches.test(
                    new ColumnPos(
                        world.provider.dimensionId,
                        (int) Math.floor(point.x()) >> 4,
                        (int) Math.floor(point.z()) >> 4)))
                    return point;
            }
            return null;
        }

        private void write(ByteBuf out) {
            ByteBufUtils.writeUTF8String(out, name);
            out.writeBoolean(sky)
                .writeLong(time)
                .writeLong(ticks)
                .writeFloat(angle)
                .writeInt(moon)
                .writeFloat(rain);
            // Legacy packets have a four-bit sky value and no extension. Fair weather keeps their exact layout.
            out.writeByte(skyDarkening | (thunder > 0 ? THUNDER : 0) | (lightning != null ? LIGHTNING : 0));
            for (float level : levels) out.writeFloat(level);
            if (thunder > 0) out.writeFloat(thunder);
            if (lightning != null) out.writeDouble(lightning.x())
                .writeDouble(lightning.y())
                .writeDouble(lightning.z());
        }

        private static Atmosphere read(ByteBuf in) {
            String name = ByteBufUtils.readUTF8String(in);
            boolean sky = in.readBoolean();
            long time = in.readLong(), ticks = in.readLong();
            float angle = in.readFloat();
            int moon = in.readInt();
            float rain = in.readFloat();
            int header = in.readUnsignedByte();
            float[] levels = readLevels(in);
            float thunder = (header & THUNDER) == 0 ? 0 : in.readFloat();
            Vec3D bolt = (header & LIGHTNING) == 0 ? null
                : new Vec3D(in.readDouble(), in.readDouble(), in.readDouble());
            return new Atmosphere(
                name,
                sky,
                time,
                ticks,
                angle,
                moon,
                rain,
                header & ~(THUNDER | LIGHTNING),
                levels,
                thunder,
                bolt);
        }

        private static float[] readLevels(ByteBuf in) {
            float[] levels = new float[16];
            for (int i = 0; i < levels.length; i++) levels[i] = in.readFloat();
            return levels;
        }
    }

    private int dimension;
    private Atmosphere sky;
    private List<Actor> actors;
    private List<SceneAppearance> outgoing = List.of();
    private Map<Integer, SceneAppearance> incoming = Map.of();

    public SceneMessage() {}

    public SceneMessage(WorldServer world, List<Actor> actors) {
        this(world, actors, column -> true);
    }

    public SceneMessage(WorldServer world, List<Actor> actors, Predicate<ColumnPos> watches) {
        this(world, actors, watches, null);
    }

    public SceneMessage(WorldServer world, List<Actor> actors, Predicate<ColumnPos> watches,
        SceneAppearance.Sender sender) {
        if (actors.size() > LIMIT) throw new IllegalArgumentException("Too many actors");
        dimension = world.provider.dimensionId;
        sky = Atmosphere.of(world, watches);
        this.actors = List.copyOf(actors);
        if (sender != null) outgoing = sender.capture(world, this.actors);
    }

    @Override
    public void fromBytes(ByteBuf in) {
        dimension = in.readInt();
        sky = Atmosphere.read(in);
        int count = in.readUnsignedByte();
        if (count > LIMIT) throw new IllegalArgumentException("Invalid scene header");
        actors = new ArrayList<>(count);
        for (int i = 0; i < count; i++) actors.add(Actor.read(in, dimension));
        incoming = SceneAppearance.read(in, actors);
        if (in.isReadable()) throw new IllegalArgumentException("Trailing scene data");
    }

    @Override
    public void toBytes(ByteBuf out) {
        out.writeInt(dimension);
        sky.write(out);
        out.writeByte(actors.size());
        actors.forEach(actor -> actor.write(out, actors));
        SceneAppearance.write(out, outgoing);
    }

    public static class Handler implements IMessageHandler<SceneMessage, IMessage> {

        @Override
        public IMessage onMessage(SceneMessage message, MessageContext context) {
            ClientPortals.enqueue(
                context,
                () -> ClientPortals.terrain()
                    .scene(message.dimension, message.sky, message.actors, message.incoming));
            return null;
        }
    }
}
