package dev.immersiveportals.classic.travel;

import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityList;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.EntityTrackerEntry;
import net.minecraft.entity.item.EntityBoat;
import net.minecraft.entity.item.EntityFallingBlock;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.entity.item.EntityMinecart;
import net.minecraft.entity.item.EntityTNTPrimed;
import net.minecraft.entity.item.EntityXPOrb;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.entity.projectile.EntityArrow;
import net.minecraft.entity.projectile.EntityFireball;
import net.minecraft.entity.projectile.EntityThrowable;
import net.minecraft.network.play.server.S13PacketDestroyEntities;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.util.FakePlayer;

import com.google.common.collect.MapMaker;

import cpw.mods.fml.common.network.simpleimpl.IMessage;
import cpw.mods.fml.common.network.simpleimpl.IMessageHandler;
import cpw.mods.fml.common.network.simpleimpl.MessageContext;
import dev.immersiveportals.classic.api.PortalFace;
import dev.immersiveportals.classic.api.PortalProjectile;
import dev.immersiveportals.classic.client.ActorMotion;
import dev.immersiveportals.classic.client.ClientPortals;
import dev.immersiveportals.classic.client.SceneActors;
import dev.immersiveportals.classic.core.math.Vec3D;
import dev.immersiveportals.classic.core.portal.GroupRole;
import dev.immersiveportals.classic.mixins.early.MixinPortalTracker;
import dev.immersiveportals.classic.net.PortalNetwork;
import dev.immersiveportals.classic.net.SceneAppearance;
import dev.immersiveportals.classic.net.SceneMessage.Actor;
import dev.immersiveportals.classic.net.SceneMessage.Arrow;
import dev.immersiveportals.classic.net.SceneMessage.Drop;
import dev.immersiveportals.classic.net.SceneMessage.Falling;
import dev.immersiveportals.classic.net.SceneMessage.Fuse;
import dev.immersiveportals.classic.net.SceneMessage.Living;
import dev.immersiveportals.classic.net.SceneMessage.Orb;
import io.netty.buffer.ByteBuf;

public class EntityArrivalMessage implements IMessage {

    public static final int MOTION_RANGE = 7;
    public static final int OBJECT_RANGE = 3;
    public static final float MAX_WALK_STEP = .25F;
    private static final int LIVE = 1;
    private static final int RETIRE = 2;
    private static final int SHOW = 4;
    private static final int ITEM_PHASE = 3;
    private static final int MOTION = 5;
    private static final int WITH_STEP = 0x08;
    private static final int NATIVE_SOURCE = 0x10;
    private static final int WITH_PASSAGE = 0x20;
    private static final int WITH_BASIS = 0x40;
    private static final Set<Entity> ARRIVED = Collections.newSetFromMap(
        new MapMaker().weakKeys()
            .makeMap());
    private int flags;
    private int source;
    private int previous = -1;
    private Actor actor;
    private List<Actor> links = List.of();
    private List<SceneAppearance> outgoing = List.of();
    private SceneAppearance incoming;
    private Vec3D velocity;
    private Step step;
    private Passage passage;
    private boolean nativeSource;
    private Vec3D up;
    private int gravityAge;
    private int projectileAge = -1;
    private ItemPhase itemPhase;

    private record Passage(UUID group, GroupRole role, int departing, Vec3D basis) {

        private boolean shifted() {
            return !basis.equals(Vec3D.ZERO);
        }

        private void write(ByteBuf out) {
            out.writeLong(group.getMostSignificantBits())
                .writeLong(group.getLeastSignificantBits());
            out.writeByte(role.ordinal())
                .writeInt(departing);
            if (shifted()) out.writeFloat((float) basis.x())
                .writeFloat((float) basis.y())
                .writeFloat((float) basis.z());
        }

        private static Passage read(ByteBuf in, boolean shifted) {
            var id = new UUID(in.readLong(), in.readLong());
            int face = in.readUnsignedByte(), departing = in.readInt();
            var roles = GroupRole.values();
            var basis = shifted ? new Vec3D(in.readFloat(), in.readFloat(), in.readFloat()) : Vec3D.ZERO;
            if (face >= roles.length || departing < 0 || !basis.isFinite())
                throw new IllegalArgumentException("Invalid portal passage");
            return new Passage(id, roles[face], departing, basis);
        }
    }

    /*
     * Distance is proximity for ordinary samples. A passage carries its measured approach step or zero.
     */
    private record Step(Vec3D start, float limbSwing, float amount, float previousAmount, float distance) {

        private boolean valid(Actor actor) {
            if (!start.isFinite() || !Float.isFinite(limbSwing)
                || !Float.isFinite(amount)
                || !Float.isFinite(previousAmount)
                || !(distance >= 0)) return false;
            int range = motionRange(actor);
            return range > 0 && distance <= range;
        }

        private void write(ByteBuf out) {
            out.writeDouble(start.x())
                .writeDouble(start.y())
                .writeDouble(start.z());
            out.writeFloat(limbSwing)
                .writeFloat(amount)
                .writeFloat(previousAmount)
                .writeFloat(distance);
        }

        private static Step read(ByteBuf in) {
            var start = new Vec3D(in.readDouble(), in.readDouble(), in.readDouble());
            return new Step(start, in.readFloat(), in.readFloat(), in.readFloat(), in.readFloat());
        }
    }

    public static class MotionBatch implements IMessage {

        public static final int LIMIT = 16;
        private final Actor[] actors = new Actor[LIMIT];
        private final Step[] steps = new Step[LIMIT];
        private int size;

        public boolean add(EntityArrivalMessage packet) {
            if (packet.flags != MOTION || packet.passage != null || size >= LIMIT)
                throw new IllegalArgumentException("Invalid portal motion batch");
            actors[size] = packet.actor;
            steps[size++] = packet.step;
            return size == LIMIT;
        }

        @Override
        public void toBytes(ByteBuf out) {
            out.writeByte(size);
            for (int i = 0; i < size; i++) {
                var actor = actors[i];
                out.writeInt(actor.dimension());
                actor.write(out);
                var step = steps[i];
                /*
                 * Send offsets from the exact endpoint to retain sub-block steps near the world border.
                 */
                out.writeFloat((float) (step.start.x() - actor.x()));
                out.writeFloat((float) (step.start.y() - actor.y()));
                out.writeFloat((float) (step.start.z() - actor.z()));
                if (actor.pose() instanceof Living) out.writeFloat(step.limbSwing)
                    .writeFloat(step.amount)
                    .writeFloat(step.previousAmount);
                out.writeFloat(step.distance);
            }
        }

        @Override
        public void fromBytes(ByteBuf in) {
            size = in.readUnsignedByte();
            if (size == 0 || size > LIMIT) throw new IllegalArgumentException("Invalid portal motion count");
            for (int i = 0; i < size; i++) {
                var actor = Actor.read(in, in.readInt());
                var start = new Vec3D(
                    actor.x() + in.readFloat(),
                    actor.y() + in.readFloat(),
                    actor.z() + in.readFloat());
                var step = actor.pose() instanceof Living
                    ? new Step(start, in.readFloat(), in.readFloat(), in.readFloat(), in.readFloat())
                    : new Step(start, 0, 0, 0, in.readFloat());
                if (!step.valid(actor)) throw new IllegalArgumentException("Invalid portal motion");
                actors[i] = actor;
                steps[i] = step;
            }
            if (in.isReadable()) throw new IllegalArgumentException("Trailing portal motion data");
        }

        public static class Handler implements IMessageHandler<MotionBatch, IMessage> {

            @Override
            public IMessage onMessage(MotionBatch batch, MessageContext context) {
                ClientPortals.enqueue(
                    context,
                    () -> { for (int i = 0; i < batch.size; i++) applyStep(batch.actors[i], batch.steps[i], null); });
                return null;
            }
        }
    }

    private static void applyStep(Actor actor, Step step, EntityArrivalMessage message) {
        var passage = message == null ? null : message.passage;
        var face = passage == null ? null : ClientPortals.face(passage.group(), passage.role());
        if (actor.player() != null && passage != null
            && (face == null || actor.id() != passage.departing()
                || !face.portal()
                    .targetDimension()
                    .equals(Integer.toString(actor.dimension()))))
            return;
        var start = step.start();
        if (face != null) {
            var source = face.portal()
                .dimension();
            boolean replacement = message.nativeSource && passage.departing() == message.previous
                && source.equals(Integer.toString(message.source));
            boolean same = actor.id() == passage.departing()
                && (actor.player() != null || source.equals(Integer.toString(actor.dimension())));
            if (replacement || same)
                start = ActorMotion.departure(actor, face, passage.departing(), start, passage.basis());
        }
        ActorMotion.accept(
            actor,
            start,
            step.limbSwing(),
            step.amount(),
            step.previousAmount(),
            step.distance(),
            face,
            passage == null ? -1 : passage.departing(),
            passage == null ? Vec3D.ZERO : passage.basis());
        /*
         * A travelling player keeps the same ID even when the source tracker has already retired during S07.
         */
        if (actor.player() != null && face != null) ActorMotion.retire(
            Integer.parseInt(
                face.portal()
                    .dimension()),
            passage.departing(),
            actor);
    }

    public EntityArrivalMessage() {}

    private EntityArrivalMessage(Actor actor, Vec3D velocity, Entity entity) {
        var progress = GravityTransition.progress(entity);
        if (entity instanceof PortalProjectile && namedArrow(actor)) projectileAge = entity.ticksExisted;
        flags = LIVE;
        this.actor = actor;
        this.velocity = velocity;
        this.up = progress == null ? Vec3D.UNIT_Y : progress.initialUp();
        this.gravityAge = progress == null ? 0 : progress.elapsed();
    }

    private static boolean namedArrow(Actor actor) {
        if (!(actor.pose() instanceof Arrow)) return false;
        Class<?> type = EntityList.stringToClassMapping.get(actor.type());
        return type != null && type != EntityArrow.class
            && EntityArrow.class.isAssignableFrom(type)
            && PortalProjectile.class.isAssignableFrom(type);
    }

    public static void reset() {
        ARRIVED.clear();
    }

    private static boolean vehicle(Entity entity) {
        return entity instanceof EntityMinecart || entity instanceof EntityBoat || PortalRelations.newBoat(entity);
    }

    public static boolean needsPhase(Entity entity) {
        return entity instanceof EntityItem || vehicle(entity)
            || entity.getClass() == EntityTNTPrimed.class
            || entity.getClass() == EntityArrow.class
            || entity instanceof PortalProjectile
            || entity.getClass() == EntityXPOrb.class
            || entity.getClass() == EntityFallingBlock.class
            || entity instanceof EntityThrowable
            || entity instanceof EntityFireball
            || entity instanceof EntityLivingBase && !(entity instanceof EntityPlayerMP);
    }

    /**
     * A chunk may begin tracking after the crossing, when the normal spawn still lacks animation state.
     */
    public static void startTracking(EntityPlayerMP player, Entity entity) {
        if (entity.isDead || entity.worldObj != player.worldObj || !needsPhase(entity)) return;
        if (!ARRIVED.contains(entity)) {
            if (entity instanceof EntityItem item && item instanceof ItemPhase.Holder phase
                && phase.ipclassic$phaseKnown()
                && PortalTravel.nearItem(player.getServerForPlayer(), item)) {
                var packet = phasePacket(item);
                if (packet != null) PortalNetwork.send(packet, player);
            }
            return;
        }
        var packet = trackedState(entity);
        if (packet != null) PortalNetwork.send(packet, player);
    }

    private static EntityArrivalMessage trackedState(Entity entity) {
        if (entity.isDead || PortalProjectiles.embedded(entity)) return null;
        var actor = Actor.of(entity);
        var velocity = new Vec3D(entity.motionX, entity.motionY, entity.motionZ);
        if (actor == null || actor.player() != null || !velocity.isFinite()) return null;
        return new EntityArrivalMessage(actor, velocity, entity);
    }

    public static boolean beforeWatchChange(EntityPlayerMP player, Entity entity) {
        if (entity instanceof EntityPlayerMP || !tracks(player, entity)) return false;
        var packet = trackedState(entity);
        if (packet == null) return false;
        PortalNetwork.send(packet, player);
        return true;
    }

    private static EntityArrivalMessage phasePacket(EntityItem item) {
        var state = ItemPhase.of(item);
        if (state == null) return null;
        var packet = new EntityArrivalMessage();
        packet.flags = ITEM_PHASE;
        packet.itemPhase = state;
        return packet;
    }

    /** Seed existing local trackers once when a drop first approaches an opening. */
    public static void approaching(WorldServer world, EntityItem item, ItemPhase.Holder phase) {
        var tracker = entry(world, item);
        if (tracker == null || tracker.trackingPlayers.isEmpty()) {
            phase.ipclassic$setPhaseKnown(true);
            return;
        }
        var packet = phasePacket(item);
        if (packet == null) return;
        phase.ipclassic$setPhaseKnown(true);
        for (var player : tracker.trackingPlayers) {
            if (player.worldObj == world) PortalNetwork.send(packet, player);
        }
    }

    public static void scene(EntityPlayerMP player, int source, int previous, Actor actor, List<Actor> links) {
        scene(player, source, previous, actor, links, List.of());
    }

    public static void scene(EntityPlayerMP player, int source, int previous, Actor actor, List<Actor> links,
        List<SceneAppearance> appearance) {
        scene(player, source, previous, actor, links, appearance, null, false);
    }

    public static void scene(EntityPlayerMP player, int source, int previous, Actor actor, List<Actor> links,
        List<SceneAppearance> appearance, EntityArrivalMessage motion, boolean nativeSource) {
        var packet = new EntityArrivalMessage();
        packet.flags = (previous >= 0 ? RETIRE : 0) | (actor == null ? 0 : SHOW);
        packet.source = source;
        packet.previous = previous;
        packet.actor = actor;
        packet.links = links;
        packet.outgoing = appearance;
        if (motion != null && motion.actor == actor) {
            packet.step = motion.step;
            packet.passage = motion.passage;
        }
        packet.nativeSource = nativeSource && previous >= 0
            && actor != null
            && actor.player() == null
            && actor.dimension() != source;
        if (packet.flags != 0) PortalNetwork.send(packet, player);
    }

    private static EntityTrackerEntry entry(WorldServer world, Entity entity) {
        var tracker = world.getEntityTracker();
        return tracker instanceof MixinPortalTracker access && access.ipclassic$trackedEntities()
            .lookup(entity.getEntityId()) instanceof EntityTrackerEntry entry && entry.myEntity == entity ? entry
                : null;
    }

    public static boolean tracks(EntityPlayerMP player, Entity entity) {
        if (entity.worldObj != player.worldObj || !(entity.worldObj instanceof WorldServer world)
            || world.getEntityByID(entity.getEntityId()) != entity) return false;
        var tracker = entry(world, entity);
        return tracker != null && tracker.trackingPlayers.contains(player);
    }

    public Actor actor() {
        return actor;
    }

    public Vec3D start() {
        return step == null ? null : step.start();
    }

    private static boolean visiblePlayer(EntityPlayerMP player) {
        return !(player instanceof FakePlayer) && !player.isPlayerSleeping()
            && !player.playerConqueredTheEnd
            && !player.isInvisible()
            && player.getUniqueID()
                .equals(
                    player.getGameProfile()
                        .getId())
            && PortalRelations.present(player);
    }

    public boolean current(Entity entity) {
        return flags == MOTION && entity.dimension == actor.dimension()
            && entity.getEntityId() == actor.id()
            && (actor.player() == null ? !(entity instanceof EntityPlayer)
                : entity instanceof EntityPlayerMP player && actor.player()
                    .equals(player.getUniqueID()) && visiblePlayer(player))
            && entity.posX == actor.x()
            && entity.posY == actor.y()
            && entity.posZ == actor.z()
            && !entity.isDead
            && entity.isEntityAlive()
            && motionRange(entity) > 0
            && PortalRelations.independent(entity)
            && entity.worldObj instanceof WorldServer world
            && world.getEntityByID(actor.id()) == entity;
    }

    public static int motionRange(Actor actor) {
        if (actor.player() != null && !(actor.pose() instanceof Living)) return 0;
        if (actor.pose() instanceof Living pose) return pose.vehicle() < 0 && pose.holder() < 0
            && pose.health() > 0
            && pose.death() == 0
            && Float.isFinite(pose.head())
            && Float.isFinite(pose.body()) ? MOTION_RANGE : 0;
        return actor.pose() instanceof Drop || actor.pose() instanceof Orb
            || actor.pose() instanceof Falling
            || actor.pose() instanceof Fuse ? OBJECT_RANGE : 0;
    }

    public static int motionRange(Entity entity) {
        if (entity.ridingEntity != null
            || entity.riddenByEntity != null && PortalRelations.motionPassenger(entity) == null) return 0;
        if (entity instanceof EntityLivingBase) return MOTION_RANGE;
        return entity instanceof EntityItem || entity.getClass() == EntityXPOrb.class
            || entity.getClass() == EntityFallingBlock.class
            || entity.getClass() == EntityTNTPrimed.class ? OBJECT_RANGE : 0;
    }

    /**
     * Use up to two confirmed strides to bridge missed updates for both drawing and picking.
     */
    public static boolean joins(Vec3D tail, Vec3D start, Vec3D end) {
        double gap = tail.distanceSquaredTo(start);
        if (gap <= 1.0e-6) return true;
        double stride = start.distanceSquaredTo(end);
        return stride <= MAX_WALK_STEP * MAX_WALK_STEP && gap <= 4 * stride
            && start.sub(tail)
                .dot(end.sub(start)) >= 0;
    }

    /**
     * A render step never changes the native tracker's relative packet base.
     */
    public static EntityArrivalMessage motion(Entity entity, Vec3D start, double proximity) {
        return sampledMotion(entity, start, (float) proximity);
    }

    private static EntityArrivalMessage sampledMotion(Entity entity, Vec3D start, float distance) {
        if (motionRange(entity) == 0 || entity.isDead
            || entity instanceof EntityPlayer && (!(entity instanceof EntityPlayerMP player) || !visiblePlayer(player))
            || !PortalRelations.independent(entity)
            || !start.isFinite()
            || !(entity.worldObj instanceof WorldServer world)
            || !PortalTravel.active(world)
            || world.getEntityByID(entity.getEntityId()) != entity) return null;
        var actor = Actor.visible(entity);
        if (actor == null) return null;
        var step = entity instanceof EntityLivingBase living
            ? new Step(start, living.limbSwing, living.limbSwingAmount, living.prevLimbSwingAmount, distance)
            : new Step(start, 0, 0, 0, distance);
        if (!step.valid(actor)) return null;
        var packet = new EntityArrivalMessage();
        packet.flags = MOTION;
        packet.actor = actor;
        packet.step = step;
        return packet;
    }

    public static EntityArrivalMessage crossing(Entity entity, Vec3D start, PortalFace face, int departing,
        Vec3D basis) {
        return crossing(entity, start, face, departing, basis, 0);
    }

    public static EntityArrivalMessage crossing(Entity entity, Vec3D start, PortalFace face, int departing, Vec3D basis,
        float approachStep) {
        if (!basis.isFinite() || basis.maxAbsComponent() > Float.MAX_VALUE) return null;
        /*
         * Older clients already give every such distance full weight. Ordinary motion keeps its proximity.
         */
        boolean measured = face != null && departing >= 0 && approachStep > 0 && approachStep <= MAX_WALK_STEP;
        var packet = sampledMotion(entity, start, measured ? approachStep : 0);
        if (packet != null && face != null && departing >= 0) packet.passage = new Passage(
            face.group()
                .id(),
            face.role(),
            departing,
            basis);
        return packet;
    }

    /**
     * A single stationary sample identifies a stop below the native tracker's movement threshold.
     */
    public EntityArrivalMessage stopped(Entity entity) {
        if (!current(entity)) return null;
        return motion(entity, new Vec3D(actor.x(), actor.y(), actor.z()), passage == null ? step.distance() : 0);
    }

    /**
     * Keep departing observers in phase until vanilla delivers their queued removal on the next player tick.
     */
    public static void updateTracking(WorldServer world, Entity original, Entity entity) {
        if (entity instanceof EntityPlayerMP) return;
        if (original != entity) {
            if (world.getEntityByID(original.getEntityId()) != original) return;
            var tracker = entry(world, original);
            if (tracker == null || tracker.trackingPlayers.isEmpty()) return;
            var remove = new S13PacketDestroyEntities(original.getEntityId());
            for (var player : tracker.trackingPlayers) {
                if (player.worldObj == world) player.playerNetServerHandler.sendPacket(remove);
            }
            return;
        }
        var entry = entry(world, entity);
        if (entry == null) return;
        if (entry.trackingPlayers.isEmpty() || !needsPhase(entity)) {
            entry.sendEventsToPlayers(world.playerEntities);
            return;
        }
        var previous = entry.trackingPlayers.toArray(new EntityPlayerMP[0]);
        entry.sendEventsToPlayers(world.playerEntities);
        EntityArrivalMessage packet = null;
        for (var player : previous) {
            if (player.worldObj != world || entry.trackingPlayers.contains(player)) continue;
            if (packet == null) {
                if (entity.worldObj != world) return;
                packet = trackedState(entity);
                if (packet == null) return;
            }
            PortalNetwork.send(packet, player);
        }
    }

    public static void publish(WorldServer world, Entity entity) {
        ARRIVED.remove(entity);
        // Vanilla tests the previous packet position when a passenger starts watching a new chunk. Publish
        // before any player changes chunks, and refresh tracking only after the whole group has arrived.
        var entry = entry(world, entity);
        if (entry != null) {
            // A spawn packet may already have reached the client on tick zero. Vanilla omits that tick's
            // teleport and ArchaicFix also retains its old position. Publish the move as a normal update
            // without advancing the tracker's regular update schedule a second time.
            int tick = Math.max(1, entry.ticks);
            entry.ticks = tick;
            try {
                entry.sendLocationToAllClients(List.of());
            } finally {
                entry.ticks = tick;
            }
        }
    }

    /**
     * Refresh subscriptions first. Even an in-place transfer can bring a new entity into tracking range.
     */
    public static void afterSpawn(WorldServer world, Entity entity, PortalMotion arrival) {
        afterSpawn(world, entity, arrival, Set.of());
    }

    public static void afterSpawn(WorldServer world, Entity entity, PortalMotion arrival,
        Set<EntityPlayerMP> informed) {
        if (needsPhase(entity)) ARRIVED.add(entity);
        if (entity instanceof ItemPhase.Holder phase) phase.ipclassic$setPhaseKnown(true);
        var tracker = entry(world, entity);
        if (tracker == null || tracker.trackingPlayers.isEmpty()) return;
        var actor = Actor.of(entity);
        if (actor == null || actor.player() != null) return;
        /*
         * Tick zero skips relative movement after the spawn packet. Sample a moving root on the next tracker pass.
         */
        var velocity = arrival.velocity();
        if (tracker.ticks == 0 && tracker.updateFrequency == 3
            && entity.ridingEntity == null
            && (actor.pose() instanceof Living || vehicle(entity))
            && (Math.abs(velocity.x()) >= 0.125 || Math.abs(velocity.y()) >= 0.125
                || Math.abs(velocity.z()) >= 0.125)) {
            tracker.ticks = 1;
            entity.isAirBorne = true;
        }
        var packet = new EntityArrivalMessage(actor, velocity, entity);
        for (var player : tracker.trackingPlayers) {
            if (player.worldObj == world && !informed.contains(player)) PortalNetwork.send(packet, player);
        }
    }

    @Override
    public void fromBytes(ByteBuf in) {
        projectileAge = -1;
        int encoded = in.readUnsignedByte();
        flags = encoded & 7;
        boolean show = flags == SHOW || flags == (RETIRE | SHOW);
        int extra = encoded & ~7;
        gravityAge = flags == LIVE ? encoded >>> 3 : 0;
        boolean moving = flags == MOTION || show && (extra & WITH_STEP) != 0;
        boolean crossing = moving && (extra & WITH_PASSAGE) != 0;
        int allowed = (show ? WITH_STEP | NATIVE_SOURCE : 0) | (moving ? WITH_PASSAGE : 0);
        if (crossing) allowed |= WITH_BASIS;
        if (gravityAge >= GravityTransition.DURATION || flags != LIVE && (extra & ~allowed) != 0)
            throw new IllegalArgumentException("Invalid entity arrival options");
        step = null;
        passage = null;
        nativeSource = show && (extra & NATIVE_SOURCE) != 0;
        if (flags == ITEM_PHASE) {
            itemPhase = ItemPhase.read(in);
            return;
        }
        if (flags != LIVE && flags != RETIRE && flags != MOTION && !show)
            throw new IllegalArgumentException("Invalid entity arrival flags");
        if ((flags & RETIRE) != 0) {
            source = in.readInt();
            previous = in.readInt();
            if (previous < 0) throw new IllegalArgumentException("Invalid previous entity");
        }
        if (flags != RETIRE) actor = Actor.read(in, in.readInt());
        if (nativeSource && (flags != (RETIRE | SHOW) || actor.player() != null || actor.dimension() == source))
            throw new IllegalArgumentException("Invalid source tracker");
        if (moving) {
            step = Step.read(in);
            if (!step.valid(actor)) throw new IllegalArgumentException("Invalid actor motion");
            if (crossing) {
                passage = Passage.read(in, (extra & WITH_BASIS) != 0);
                if (actor.player() != null && passage.departing() != actor.id())
                    throw new IllegalArgumentException("Invalid portal player identity");
            }
        }
        if (show && in.isReadable()) incoming = SceneAppearance.read(in, List.of(actor))
            .get(actor.id());
        if (flags == LIVE) {
            velocity = new Vec3D(in.readDouble(), in.readDouble(), in.readDouble());
            up = new Vec3D(in.readFloat(), in.readFloat(), in.readFloat());
            if (actor.player() != null || !velocity.isFinite()
                || !up.isFinite()
                || Math.abs(up.lengthSquared() - 1) > 0.001)
                throw new IllegalArgumentException("Invalid entity arrival");
            if (in.readableBytes() == Integer.BYTES && namedArrow(actor)) {
                projectileAge = in.readInt();
                if (projectileAge < 0) throw new IllegalArgumentException("Invalid projectile age");
            }
        }
        if (in.isReadable()) throw new IllegalArgumentException("Trailing entity arrival data");
    }

    @Override
    public void toBytes(ByteBuf out) {
        int options = flags == LIVE ? gravityAge << 3
            : (step != null && flags != MOTION ? WITH_STEP : 0) | (nativeSource ? NATIVE_SOURCE : 0)
                | (passage == null ? 0 : WITH_PASSAGE | (passage.shifted() ? WITH_BASIS : 0));
        out.writeByte(flags | options);
        if (flags == ITEM_PHASE) {
            itemPhase.write(out);
            return;
        }
        if ((flags & RETIRE) != 0) out.writeInt(source)
            .writeInt(previous);
        if (flags == RETIRE) return;
        out.writeInt(actor.dimension());
        actor.write(out, links);
        if (step != null) step.write(out);
        if (passage != null) passage.write(out);
        if (flags == MOTION) return;
        if (flags != LIVE) {
            SceneAppearance.write(out, outgoing);
            return;
        }
        out.writeDouble(velocity.x())
            .writeDouble(velocity.y())
            .writeDouble(velocity.z());
        out.writeFloat((float) up.x())
            .writeFloat((float) up.y())
            .writeFloat((float) up.z());
        if (projectileAge >= 0) out.writeInt(projectileAge);
    }

    public static class Handler implements IMessageHandler<EntityArrivalMessage, IMessage> {

        @Override
        public IMessage onMessage(EntityArrivalMessage packet, MessageContext context) {
            ClientPortals.enqueue(context, () -> {
                if (packet.flags == ITEM_PHASE) SceneActors.phase(packet.itemPhase);
                else if (packet.flags == LIVE) SceneActors
                    .arrive(packet.actor, packet.velocity, packet.up, packet.gravityAge, packet.projectileAge);
                else {
                    if (packet.flags != MOTION) ClientPortals.terrain()
                        .crossing(packet.source, packet.previous, packet.actor, packet.incoming);
                    if (packet.step != null) applyStep(packet.actor, packet.step, packet);
                    if (packet.nativeSource) ActorMotion.retire(packet.source, packet.previous, packet.actor);
                }
            });
            return null;
        }
    }
}
