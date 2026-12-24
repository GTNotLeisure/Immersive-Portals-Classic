package dev.immersiveportals.classic.client;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import net.minecraft.block.Block;
import net.minecraft.client.Minecraft;
import net.minecraft.client.entity.EntityOtherPlayerMP;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityAgeable;
import net.minecraft.entity.EntityList;
import net.minecraft.entity.EntityLiving;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.SharedMonsterAttributes;
import net.minecraft.entity.item.EntityFallingBlock;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.entity.item.EntityPainting;
import net.minecraft.entity.item.EntityPainting.EnumArt;
import net.minecraft.entity.item.EntityTNTPrimed;
import net.minecraft.entity.item.EntityXPOrb;
import net.minecraft.entity.monster.EntityZombie;
import net.minecraft.entity.passive.EntityChicken;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.projectile.EntityArrow;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.util.MathHelper;
import net.minecraft.world.World;
import net.minecraftforge.client.MinecraftForgeClient;

import com.mojang.authlib.GameProfile;

import dev.immersiveportals.classic.ImmersivePortals;
import dev.immersiveportals.classic.api.client.RenderViews;
import dev.immersiveportals.classic.client.render.PortalActorSlice;
import dev.immersiveportals.classic.client.render.PortalCompatibility;
import dev.immersiveportals.classic.compat.CollectibleItems;
import dev.immersiveportals.classic.compat.EfrBoats;
import dev.immersiveportals.classic.config.PortalConfig;
import dev.immersiveportals.classic.core.math.Quat;
import dev.immersiveportals.classic.core.math.Vec3D;
import dev.immersiveportals.classic.mixins.early.AccessorPortalBoat;
import dev.immersiveportals.classic.mixins.early.AccessorPortalEntityPass;
import dev.immersiveportals.classic.mixins.early.AccessorPortalEntityQueue;
import dev.immersiveportals.classic.mixins.early.MixinPortalArrow;
import dev.immersiveportals.classic.net.SceneAppearance;
import dev.immersiveportals.classic.net.SceneFlight;
import dev.immersiveportals.classic.net.SceneMessage;
import dev.immersiveportals.classic.net.SceneMessage.Actor;
import dev.immersiveportals.classic.net.SceneMessage.Arrow;
import dev.immersiveportals.classic.net.SceneMessage.Drop;
import dev.immersiveportals.classic.net.SceneMessage.Falling;
import dev.immersiveportals.classic.net.SceneMessage.Fuse;
import dev.immersiveportals.classic.net.SceneMessage.Living;
import dev.immersiveportals.classic.net.SceneMessage.Orb;
import dev.immersiveportals.classic.net.SceneMessage.Registered;
import dev.immersiveportals.classic.net.SceneMessage.Vehicle;
import dev.immersiveportals.classic.travel.GravityTransition;
import dev.immersiveportals.classic.travel.ItemPhase;
import dev.immersiveportals.classic.travel.PortalPickup;
import dev.immersiveportals.classic.travel.PortalProjectiles;

public class SceneActors {

    public interface CartArrival {

        public void ipclassic$arrive(boolean moving);
    }

    private static final int INTERPOLATION_TICKS = SceneMessage.INTERVAL;
    private static final double SNAP_DISTANCE = 32;
    private static final double NATIVE_DISTANCE_SQ = 8 * 8;
    private final Map<Integer, Entity> entities = new HashMap<>();
    private final Set<String> unsupported = new HashSet<>();
    private final Set<Integer> locallyTracked = new HashSet<>();
    private final Set<Integer> retained = new HashSet<>();
    private final Map<Integer, Arrival> arrivals = new HashMap<>();
    private Map<Integer, Actor> targets = new HashMap<>();
    private Map<Integer, Actor> next = new HashMap<>();
    private int remaining;
    private long revision;
    private final Set<Class<?>> failed = new HashSet<>();
    private final World scene;
    private final Set<Integer> initialized = new HashSet<>();

    private static class Arrival {

        private int scenes;
        private int samples;
        private int pending;
        private double remaining;
        private double steps;

        private void sample(Actor previous, Actor current, boolean full) {
            if (previous == null
                || previous.x() == current.x() && previous.y() == current.y() && previous.z() == current.z()) return;
            if (pending < INTERPOLATION_TICKS) pending++;
            if (samples++ == 0) remaining = 1;
            else if (scenes == SceneMessage.ARRIVAL_SCENES)
                remaining = full ? INTERPOLATION_TICKS - 1 : INTERPOLATION_TICKS;
            else remaining = Math.min(INTERPOLATION_TICKS, 1 + (samples - 1) * 0.5);
        }

        private void advance(int fallback) {
            /*
             * Several server steps can arrive in one client tick while the destination is loading.
             */
            remaining = Math.max(remaining, pending);
            pending = 0;
            steps = remaining <= 0 ? fallback : Math.max(1, remaining);
            if (remaining > 0) remaining = steps - 1;
        }
    }

    public SceneActors() {
        this(null);
    }

    public SceneActors(World scene) {
        this.scene = scene;
    }

    public long revision() {
        return revision;
    }

    public Entity entity(int id) {
        return entities.get(id);
    }

    public void accept(List<Actor> updates) {
        accept(updates, Map.of());
    }

    public void accept(List<Actor> updates, Map<Integer, SceneAppearance> appearances) {
        revision++;
        var world = Minecraft.getMinecraft().theWorld;
        retained.clear();
        if (world != null && PortalConfig.renderEntities) {
            for (var actor : updates) {
                if (!next.containsKey(actor.id()) && update(world, actor, false)) next.put(actor.id(), actor);
            }
            // A new scene can arrive before vanilla has spawned the entities in the destination chunks.
            for (var previous : targets.values()) {
                if (next.size() >= SceneMessage.LIMIT) break;
                if (!next.containsKey(previous.id()) && keepUntilSpawned(previous, world)) {
                    next.put(previous.id(), previous);
                    retained.add(previous.id());
                }
            }
        }
        if (!arrivals.isEmpty()) {
            for (var it = arrivals.entrySet()
                .iterator(); it.hasNext();) {
                var entry = it.next();
                var id = entry.getKey();
                var arrival = entry.getValue();
                var current = next.get(id);
                if (current == null || retained.contains(id) || ++arrival.scenes > SceneMessage.ARRIVAL_SCENES)
                    it.remove();
                else arrival.sample(targets.get(id), current, true);
            }
        }
        var old = targets;
        targets = next;
        next = old;
        next.clear();
        entities.keySet()
            .retainAll(targets.keySet());
        initialized.retainAll(targets.keySet());
        // Construct every proxy before reading additional spawn data that can name another actor in this scene.
        for (var actor : targets.values()) {
            configure(actor, appearances.get(actor.id()));
        }
        // Once the live tracker disappears, only a newer server sample may replace its last visible position.
        locallyTracked.clear();
        remaining = INTERPOLATION_TICKS;
        publish();
    }

    private void configure(Actor actor, SceneAppearance appearance) {
        var entity = entities.get(actor.id());
        if (entity == null) return;
        try {
            if (entity.riddenByEntity != null
                && entities.get(entity.riddenByEntity.getEntityId()) != entity.riddenByEntity)
                entity.riddenByEntity = null;
            if (appearance != null && scene != null) {
                boolean applied = appearance.apply(entity, !initialized.contains(actor.id()));
                if (entity.worldObj != scene || entity.dimension != actor.dimension()
                    || entity.getEntityId() != actor.id()
                    || entity.isDead) {
                    entities.remove(actor.id());
                    initialized.remove(actor.id());
                    return;
                }
                if (applied) initialized.add(actor.id());
                if (actor.pose() instanceof Drop drop && entity instanceof EntityItem item) stack(item, drop);
            }
            if (actor.pose() instanceof Living pose) attach(entity, pose);
        } catch (RuntimeException | LinkageError failure) {
            warn(entity, failure);
        }
    }

    private static void stack(EntityItem item, Drop drop) {
        var stack = CollectibleItems.stack(item);
        if (stack != null && Item.getIdFromItem(stack.getItem()) == drop.item()
            && stack.getItemDamage() == drop.damage()) {
            stack.stackSize = drop.count();
        } else {
            var type = Item.getItemById(drop.item());
            if (type != null) item.setEntityItemStack(new ItemStack(type, drop.count(), drop.damage()));
        }
    }

    protected void warn(Entity entity, Throwable failure) {
        if (failed.add(entity.getClass())) ImmersivePortals.LOG.warn(
            "Skipping unsupported proxy operation for {}",
            entity.getClass()
                .getName(),
            failure);
    }

    private boolean update(World world, Actor actor, boolean crossing) {
        if (scene != null) world = scene;
        boolean mob = actor.player() == null && (actor.pose() instanceof Living || actor.pose() instanceof Registered);
        if (mob && unsupported.contains(actor.type())) return false;
        try {
            var entity = entities.get(actor.id());
            boolean fresh = entity == null || entity.worldObj != world || !matches(targets.get(actor.id()), actor);
            if (fresh) {
                entity = make(actor, world);
                if (entity == null || entity.worldObj != world) {
                    if (mob) unsupported.add(actor.type());
                    return false;
                }
                initialized.remove(actor.id());
                arrivals.remove(actor.id());
                entity.setEntityId(actor.id());
                entity.dimension = actor.dimension();
                entities.put(actor.id(), entity);
            }
            boolean snap = crossing || fresh
                || entity.getDistanceSq(actor.x(), actor.y(), actor.z()) > SNAP_DISTANCE * SNAP_DISTANCE;
            applyPose(entity, actor, snap);
            return true;
        } catch (RuntimeException | LinkageError ex) {
            var entity = entities.get(actor.id());
            if (entity != null) warn(entity, ex);
            else if (unsupported.add(actor.type()))
                ImmersivePortals.LOG.warn("Skipping unsupported remote entity {}", actor.type(), ex);
            return false;
        }
    }

    /**
     * Apply only this actor, without restarting interpolation for the rest of the scene.
     */
    public void crossing(int previous, Actor actor) {
        crossing(previous, actor, null);
    }

    public void crossing(int previous, Actor actor, SceneAppearance appearance) {
        revision++;
        try {
            replace(previous, actor, appearance);
        } finally {
            publish();
        }
    }

    private void replace(int previous, Actor actor, SceneAppearance appearance) {
        if (previous >= 0 && (actor == null || actor.id() != previous)) remove(previous);
        if (actor == null) return;
        var world = Minecraft.getMinecraft().theWorld;
        boolean moving = previous < 0 && appearance == null && matches(targets.get(actor.id()), actor);
        if (targets.size() >= SceneMessage.LIMIT && !targets.containsKey(actor.id()) && !retained.isEmpty()) remove(
            retained.iterator()
                .next());
        if (world == null || !PortalConfig.renderEntities
            || targets.size() >= SceneMessage.LIMIT && !targets.containsKey(actor.id())
            || !update(world, actor, !moving)) {
            remove(actor.id());
            return;
        }
        var prior = targets.put(actor.id(), actor);
        if (moving) arrivals.computeIfAbsent(actor.id(), ignored -> new Arrival())
            .sample(prior, actor, false);
        else arrivals.put(actor.id(), new Arrival());
        retained.remove(actor.id());
        locallyTracked.remove(actor.id());
        configure(actor, appearance);
    }

    private void remove(int id) {
        initialized.remove(id);
        var old = entities.remove(id);
        targets.remove(id);
        arrivals.remove(id);
        retained.remove(id);
        locallyTracked.remove(id);
        detach(old);
    }

    private void detach(Entity old) {
        if (old == null) return;
        for (var entity : entities.values()) {
            if (entity.ridingEntity == old) entity.ridingEntity = null;
            if (entity.riddenByEntity == old) entity.riddenByEntity = null;
            if (entity instanceof EntityLiving mob && mob.getLeashedToEntity() == old) mob.clearLeashed(false, false);
        }
    }

    private void attach(Entity entity, Living pose) {
        var vehicle = entities.get(pose.vehicle());
        if (vehicle == entity) vehicle = null;
        var previous = entity.ridingEntity;
        if (previous != null && previous != vehicle
            && previous.riddenByEntity == entity
            && entities.get(previous.getEntityId()) == previous) previous.riddenByEntity = null;
        entity.ridingEntity = vehicle;
        /*
         * A multi-seat mod may report several riders against a single hull. Preserve every forward link.
         */
        if (vehicle != null && vehicle.riddenByEntity == null) vehicle.riddenByEntity = entity;
        if (entity instanceof EntityLiving mob) {
            var holder = entities.get(pose.holder());
            if (holder instanceof EntityLivingBase && holder != mob) {
                if (holder != mob.getLeashedToEntity()) mob.setLeashedToEntity(holder, false);
            } else if (mob.getLeashed()) {
                mob.clearLeashed(false, false);
            }
        }
    }

    private boolean keepUntilSpawned(Actor actor, World world) {
        if (world == null || !PortalConfig.renderEntities
            || !PortalHandoff.retainActor(actor.dimension(), actor.x(), actor.z())) return false;
        if (world.provider.dimensionId == actor.dimension() && nativePass(world)) {
            var live = registered(world, actor);
            if (live != null && live.addedToChunk) {
                var proxy = entities.get(actor.id());
                if (proxy != null && live.getDistanceSqToEntity(proxy) < NATIVE_DISTANCE_SQ) trackLanding(live);
                ActorMotion.takeOver(proxy, live);
                return false;
            }
        }
        return true;
    }

    private static boolean matches(Actor previous, Actor actor) {
        if (previous == null || !Objects.equals(previous.player(), actor.player())
            || !previous.type()
                .equals(actor.type())
            || previous.pose()
                .getClass()
                != actor.pose()
                    .getClass()) {
            return false;
        }
        if (previous.pose() instanceof Drop a && actor.pose() instanceof Drop b) {
            return a.item() == b.item() && a.damage() == b.damage();
        }
        if (actor.pose() instanceof Vehicle vehicle) return vehicle.equals(previous.pose());
        if (previous.pose() instanceof Falling a && actor.pose() instanceof Falling b)
            return a.block() == b.block() && a.metadata() == b.metadata();
        return true;
    }

    protected static void applyPose(Entity entity, Actor actor, boolean snap) {
        if (entity instanceof EntityItem item && actor.pose() instanceof Drop drop) {
            stack(item, drop);
            // Let the renderer's clock advance through small network delays without jumping backwards.
            if (snap || Math.abs((long) item.age - drop.age()) > 2 * INTERPOLATION_TICKS) item.age = drop.age();
            item.hoverStart = drop.hoverStart();
        } else if (actor.pose() instanceof Registered pose) {
            entity.ticksExisted = pose.age();
            entity.motionX = pose.motionX();
            entity.motionY = pose.motionY();
            entity.motionZ = pose.motionZ();
        } else if (entity instanceof EntityTNTPrimed tnt && actor.pose() instanceof Fuse pose) {
            tnt.fuse = pose.ticks();
        } else if (entity instanceof EntityArrow arrow && actor.pose() instanceof Arrow pose) {
            arrow.arrowShake = pose.shake();
            arrow.setIsCritical(pose.critical());
        } else if (entity instanceof EntityXPOrb orb && actor.pose() instanceof Orb pose) {
            orb.xpValue = pose.value();
            if (snap || Math.abs((long) orb.xpColor - pose.color()) > 2 * INTERPOLATION_TICKS)
                orb.xpColor = pose.color();
        } else if (actor.pose() instanceof SceneFlight flight) {
            flight.apply(entity);
        } else if (entity instanceof EntityFallingBlock falling && actor.pose() instanceof Falling pose) {
            falling.field_145812_b = pose.ticks();
        } else if (entity instanceof EntityLivingBase living && actor.pose() instanceof Living pose) {
            living.setSneaking(pose.sneaking());
            // Only the detached scene proxy receives this state. Vanilla owns the live entity after a crossing.
            if (living.getMaxHealth() != pose.maxHealth()) {
                living.getEntityAttribute(SharedMonsterAttributes.maxHealth)
                    .setBaseValue(pose.maxHealth());
            }
            if (living.getHealth() != pose.health()) living.setHealth(pose.health());
            living.onGround = pose.grounded();
            living.hurtTime = pose.hurt();
            living.deathTime = pose.death();
            if (living.isChild() != pose.child()) {
                if (living instanceof EntityAgeable animal) animal.setGrowingAge(pose.child() ? -1 : 0);
                if (living instanceof EntityZombie zombie) zombie.setChild(pose.child());
            }
            if (snap) {
                living.prevRotationYawHead = living.rotationYawHead = pose.head();
                living.prevRenderYawOffset = living.renderYawOffset = pose.body();
                living.prevSwingProgress = living.swingProgress = pose.swing();
                living.isSwingInProgress = pose.swinging();
            }
        }
        if (snap) {
            entity.setPositionAndRotation(actor.x(), actor.y(), actor.z(), actor.yaw(), actor.pitch());
            entity.lastTickPosX = entity.prevPosX = entity.posX;
            entity.lastTickPosY = entity.prevPosY = entity.posY;
            entity.lastTickPosZ = entity.prevPosZ = entity.posZ;
        }
    }

    public Iterable<Entity> entities() {
        return entities.values();
    }

    /*
     * Index detached proxies without invoking native spawn, ticking, collision or chunk ownership callbacks.
     */
    private void publish() {
        if (!(scene instanceof RemoteBlocks world)) return;
        world.loadedEntityList.clear();
        world.playerEntities.clear();
        for (var entity : entities.values()) {
            if (entity.worldObj != world || entity.isDead) continue;
            locate(entity);
            world.loadedEntityList.add(entity);
            if (entity instanceof EntityPlayer player) world.playerEntities.add(player);
        }
        world.indexActors();
    }

    private static boolean locate(Entity entity) {
        int x = MathHelper.floor_double(entity.posX) >> 4;
        int y = MathHelper.clamp_int(MathHelper.floor_double(entity.posY) >> 4, 0, 15);
        int z = MathHelper.floor_double(entity.posZ) >> 4;
        if (x == entity.chunkCoordX && y == entity.chunkCoordY && z == entity.chunkCoordZ) return false;
        entity.chunkCoordX = x;
        entity.chunkCoordY = y;
        entity.chunkCoordZ = z;
        return true;
    }

    protected void release() {
        entities.clear();
        targets.clear();
        next.clear();
        retained.clear();
        arrivals.clear();
        initialized.clear();
        locallyTracked.clear();
        remaining = 0;
        revision++;
        publish();
    }

    public void tick() {
        long before = revision;
        if (!retained.isEmpty()) {
            var world = Minecraft.getMinecraft().theWorld;
            retained.removeIf(id -> {
                if (keepUntilSpawned(targets.get(id), world)) return false;
                revision++;
                targets.remove(id);
                detach(entities.remove(id));
                initialized.remove(id);
                locallyTracked.remove(id);
                return true;
            });
        }
        /*
         * Resolve every clock before movement, independent of the order of the mount and its passengers.
         */
        if (!arrivals.isEmpty()) for (var arrival : arrivals.values()) arrival.advance(remaining);
        boolean moved = false;
        for (var entry : entities.entrySet()) {
            var entity = entry.getValue();
            try {
                advance(entry.getKey(), entity, targets.get(entry.getKey()));
                if (scene instanceof RemoteBlocks) moved |= locate(entity);
            } catch (RuntimeException | LinkageError failure) {
                warn(entity, failure);
            }
        }
        if (revision != before) publish();
        else if (moved && scene instanceof RemoteBlocks world) world.indexActors();
        if (remaining > 0) remaining--;
    }

    private void advance(Integer id, Entity entity, Actor target) {
        entity.ticksExisted++;
        if (entity instanceof EntityItem item) item.age++;
        if (entity instanceof EntityXPOrb orb) orb.xpColor++;
        if (entity instanceof EntityFallingBlock falling) falling.field_145812_b++;
        if (entity instanceof EntityTNTPrimed tnt && tnt.fuse > 0) tnt.fuse--;
        if (entity instanceof EntityArrow arrow && arrow.arrowShake > 0) arrow.arrowShake--;
        entity.lastTickPosX = entity.prevPosX = entity.posX;
        entity.lastTickPosY = entity.prevPosY = entity.posY;
        entity.lastTickPosZ = entity.prevPosZ = entity.posZ;
        entity.prevRotationYaw = entity.rotationYaw;
        entity.prevRotationPitch = entity.rotationPitch;
        boolean held = retained.contains(id);
        var arrival = arrivals.isEmpty() ? null : arrivals.get(id);
        if (entity.ridingEntity != null && !arrivals.isEmpty()) {
            var mount = arrivals.get(entity.ridingEntity.getEntityId());
            if (mount != null && mount.steps > 0) arrival = mount;
        }
        double steps = arrival == null ? remaining : arrival.steps;
        Entity live = held ? null : tracked(entity, target);
        if (live != null) {
            locallyTracked.add(id);
            entity.setPosition(live.posX, live.posY, live.posZ);
            entity.rotationYaw = live.rotationYaw;
            entity.rotationPitch = live.rotationPitch;
            if (entity instanceof EntityItem proxy && live instanceof EntityItem item) {
                // A stale scene must never rewind a newer live arrival.
                if (item.ticksExisted <= 1 && item.age <= 1
                    && !(item instanceof ItemPhase.Holder phase && phase.ipclassic$phaseKnown()))
                    alignPhase(item, proxy.age, proxy.hoverStart);
                if (item.getClass() == EntityItem.class) {
                    proxy.age = item.age;
                    proxy.hoverStart = item.hoverStart;
                }
            }
        } else if (!held && steps > 0 && !locallyTracked.contains(id)) {
            entity.setPosition(
                entity.posX + (target.x() - entity.posX) / steps,
                entity.posY + (target.y() - entity.posY) / steps,
                entity.posZ + (target.z() - entity.posZ) / steps);
            entity.rotationYaw += MathHelper.wrapAngleTo180_float(target.yaw() - entity.rotationYaw) / steps;
            entity.rotationPitch += (target.pitch() - entity.rotationPitch) / steps;
        }
        if (live != null) {
            entity.motionX = live.motionX;
            entity.motionY = live.motionY;
            entity.motionZ = live.motionZ;
        } else if (!(target.pose() instanceof Registered)) {
            entity.motionX = entity.posX - entity.prevPosX;
            entity.motionY = entity.posY - entity.prevPosY;
            entity.motionZ = entity.posZ - entity.prevPosZ;
        }
        if (entity instanceof EntityLivingBase living && target.pose() instanceof Living pose) {
            animate(living, pose, (int) Math.ceil(steps));
        }
        if (scene != null && entity instanceof SceneAppearance.Animator animator)
            animator.ipclassic$animateAppearance();
    }

    public static void arrive(Actor actor, Vec3D velocity, Vec3D up) {
        arrive(actor, velocity, up, 0);
    }

    public static void arrive(Actor actor, Vec3D velocity, Vec3D up, int gravityAge) {
        arrive(actor, velocity, up, gravityAge, -1);
    }

    public static void arrive(Actor actor, Vec3D velocity, Vec3D up, int gravityAge, int projectileAge) {
        var world = Minecraft.getMinecraft().theWorld;
        if (world == null || world.provider.dimensionId != actor.dimension()) return;
        Entity live = matchingEntity(world, actor);
        if (live == null) return;
        int age = actor.pose() instanceof Registered registered ? registered.age()
            : actor.pose() instanceof Arrow ? projectileAge : -1;
        if (age >= 0 && PortalProjectiles.preservesFlightAge(live)) live.ticksExisted = age;
        if (live instanceof EntityLivingBase living && actor.pose() instanceof Living pose) {
            // Clear any in-flight three-tick interpolation without changing the base for relative tracker packets.
            living.setPositionAndRotation2(actor.x(), actor.y(), actor.z(), actor.yaw(), actor.pitch(), 0);
            living.prevRotationYawHead = living.rotationYawHead = pose.head();
            living.prevRenderYawOffset = living.renderYawOffset = pose.body();
        } else if (live instanceof EntityItem item && actor.pose() instanceof Drop drop) {
            alignPhase(item, drop.age(), drop.hoverStart());
        } else if (live instanceof EntityTNTPrimed tnt && actor.pose() instanceof Fuse fuse) {
            tnt.fuse = fuse.ticks();
        } else if (live instanceof EntityXPOrb orb && actor.pose() instanceof Orb pose) {
            orb.xpColor = pose.color();
            if (orb instanceof PortalPickup.Orb state) state.ipclassic$resetAttraction();
        } else if (live instanceof EntityArrow arrow && actor.pose() instanceof Arrow pose) {
            if (live instanceof MixinPortalArrow state) state.ipclassic$setEmbedded(false);
            arrow.arrowShake = pose.shake();
            arrow.setIsCritical(pose.critical());
        } else if (actor.pose() instanceof SceneFlight flight) {
            flight.apply(live);
        } else if (live instanceof EntityFallingBlock falling && actor.pose() instanceof Falling pose) {
            falling.field_145812_b = pose.ticks();
        } else
            if (actor.pose() instanceof Vehicle || live instanceof CartArrival || live instanceof AccessorPortalBoat) {
                /**
                 * These vehicles add interpolation ticks even when asked to snap. Clear only a confirmed arrival.
                 */
                live.setVelocity(velocity.x(), velocity.y(), velocity.z());
                live.setPositionAndRotation2(actor.x(), actor.y(), actor.z(), actor.yaw(), actor.pitch(), 0);
                if (live instanceof CartArrival cart) cart.ipclassic$arrive(velocity.lengthSquared() >= 1.0 / 64);
                else if (live instanceof AccessorPortalBoat boat) boat.ipclassic$setBoatIncrements(0);
                else if (EfrBoats.available()) EfrBoats.clearInterpolation(live);
            }
        live.setPositionAndRotation(actor.x(), actor.y(), actor.z(), actor.yaw(), actor.pitch());
        live.lastTickPosX = live.prevPosX = live.posX;
        live.lastTickPosY = live.prevPosY = live.posY;
        live.lastTickPosZ = live.prevPosZ = live.posZ;
        live.motionX = velocity.x();
        live.motionY = velocity.y();
        live.motionZ = velocity.z();
        live.onGround = false;
        reindex(live);
        if (actor.pose() instanceof Vehicle && EfrBoats.available()) {
            var seat = EfrBoats.passengerSeat(live);
            if (seat != null && seat.worldObj == world && EfrBoats.hull(seat) == live) {
                seat.copyLocationAndAnglesFrom(live);
                reindex(seat);
            }
        }
        GravityTransition.resume(live, Quat.between(Vec3D.UNIT_Y, up), 0, gravityAge);
    }

    private static void reindex(Entity entity) {
        if (entity.addedToChunk && (entity.chunkCoordX != MathHelper.floor_double(entity.posX) >> 4
            || entity.chunkCoordZ != MathHelper.floor_double(entity.posZ) >> 4
            || entity.chunkCoordY != MathHelper.floor_double(entity.posY) >> 4))
            entity.worldObj.updateEntityWithOptionalForce(entity, false);
    }

    public static void phase(ItemPhase phase) {
        var world = Minecraft.getMinecraft().theWorld;
        if (world == null || world.provider.dimensionId != phase.dimension()
            || !(world.getEntityByID(phase.entityId()) instanceof EntityItem item)
            || item.isDead) return;
        var stack = CollectibleItems.stack(item);
        if (stack == null || Item.getIdFromItem(stack.getItem()) != phase.item()
            || stack.getItemDamage() != phase.damage()) return;
        alignPhase(item, phase.age(), phase.hoverStart());
    }

    private static void alignPhase(EntityItem item, int age, float phase) {
        if (item instanceof ItemPhase.Holder state) state.ipclassic$setPhaseKnown(true);
        // Vanilla expires items only on the server. Matching age aligns both bob (age / 10) and spin (age / 20).
        if (item.getClass() == EntityItem.class) {
            item.age = age;
            item.hoverStart = phase;
            return;
        }
        /*
         * Keep the subclass clock. Bob advances twice as fast as spin and needs the remaining half of the offset.
         */
        double spinOffset = (((long) age - item.age) / 20.0) % (2 * Math.PI);
        item.hoverStart = (float) ((phase + spinOffset) % (2 * Math.PI));
        if (item instanceof ItemPhase.Holder state) state.ipclassic$setBobOffset((float) spinOffset);
    }

    private static Entity tracked(Entity proxy, Actor target) {
        var world = Minecraft.getMinecraft().theWorld;
        if (world == null || world.provider.dimensionId != target.dimension()) return null;
        var live = registered(world, target);
        if (live == null || live == proxy
            || target.player() != null && !ActorMotion.matches(target, live)
            || live.getDistanceSq(target.x(), target.y(), target.z()) > SNAP_DISTANCE * SNAP_DISTANCE) return null;
        return live;
    }

    private static boolean nativePass(World world) {
        return Minecraft.getMinecraft().renderGlobal instanceof AccessorPortalEntityPass renderer
            && renderer.ipclassic$entityWorld() == world
            && renderer.ipclassic$entityDelay() <= 0;
    }

    /**
     * Vanilla renders some EmptyChunk spawns. Portal views require real chunk membership.
     */
    public static boolean nativeVisible(World world, Entity proxy, boolean arrival) {
        if (world == null || world.provider.dimensionId != proxy.dimension
            || arrival && !nativePass(world)
            || !(proxy.worldObj instanceof RemoteBlocks remote)) return false;
        var scene = remote.actors();
        int id = proxy.getEntityId();
        var target = scene.targets.get(id);
        if (target == null || scene.entity(id) != proxy) return false;
        var live = registered(world, target);
        if (live == null || !arrival && !live.addedToChunk || !(live.getDistanceSqToEntity(proxy) < NATIVE_DISTANCE_SQ))
            return false;
        if (arrival && live.addedToChunk) trackLanding(live);
        return true;
    }

    private static void trackLanding(Entity live) {
        if (!(live instanceof EntityPlayer)) PortalHandoff.trackActor(live);
    }

    /**
     * Let the dispatcher draw the tracked replacement until its section first becomes visible.
     */
    public static boolean landingVisible(boolean visible, Entity live) {
        if (!PortalHandoff.trackingActor(live)) return visible;
        int pass = MinecraftForgeClient.getRenderPass();
        if (pass != 0 && pass != 1 || RenderViews.isRenderingPortalView() || PortalCompatibility.renderingShadows())
            return visible;
        if (visible) {
            PortalHandoff.actorVisible(live);
            return true;
        }
        var world = Minecraft.getMinecraft().theWorld;
        return world != null && live.worldObj == world
            && live.dimension == world.provider.dimensionId
            && PortalConfig.renderPortals
            && PortalConfig.renderEntities
            && PortalConfig.seamlessTravel
            && live.addedToChunk
            && PortalActorSlice.renderable(live)
            && world.getEntityByID(live.getEntityId()) == live
            && !(world instanceof AccessorPortalEntityQueue queue && queue.ipclassic$pendingSpawns()
                .contains(live));
    }

    private static Entity registered(World world, Actor target) {
        var live = target.player() == null ? matchingEntity(world, target) : world.getEntityByID(target.id());
        if (live == null || live.isDead
            || live.worldObj != world
            || live.dimension != target.dimension()
            || ActorMotion.retired(live)
            || target.player() != null && (!(live instanceof EntityPlayer) || !target.player()
                .equals(live.getUniqueID()))
            || world instanceof AccessorPortalEntityQueue queue && queue.ipclassic$pendingSpawns()
                .contains(live))
            return null;
        return live;
    }

    private static Entity matchingEntity(World world, Actor target) {
        /*
         * A queued spawn can receive its travel data before it can replace the proxy.
         */
        var live = world.getEntityByID(target.id());
        if (live == null || live.isDead
            || live instanceof EntityPlayer
            || live.worldObj != world
            || live.dimension != target.dimension()) return null;
        if (target.pose() instanceof Registered || live instanceof EntityLivingBase && target.pose() instanceof Living)
            return target.matchesType(live) ? live : null;
        if (target.pose() instanceof Drop drop && target.matchesType(live)) return carries(live, drop) ? live : null;
        if (live instanceof EntityArrow && target.pose() instanceof Arrow && target.matchesType(live)) return live;
        if (live instanceof EntityXPOrb && target.pose() instanceof Orb) return live;
        if (live instanceof EntityTNTPrimed && target.pose() instanceof Fuse) return live;
        if (target.pose() instanceof SceneFlight flight && flight.matches(live)) return live;
        if (live instanceof EntityFallingBlock falling && target.pose() instanceof Falling pose
            && Block.getIdFromBlock(falling.func_145805_f()) == pose.block()
            && falling.field_145814_a == pose.metadata()) return live;
        if (target.pose() instanceof Vehicle vehicle && vehicle.type()
            .equals(EntityList.getEntityString(live))) return live;
        return null;
    }

    protected static boolean carries(Entity entity, Drop drop) {
        if (!(entity instanceof EntityItem item)) return false;
        var stack = CollectibleItems.stack(item);
        return stack != null && Item.getIdFromItem(stack.getItem()) == drop.item()
            && stack.getItemDamage() == drop.damage();
    }

    private static void animate(EntityLivingBase living, Living pose, int steps) {
        living.prevRotationYawHead = living.rotationYawHead;
        living.prevRenderYawOffset = living.renderYawOffset;
        living.prevSwingProgress = living.swingProgress;
        if (steps > 0) {
            living.rotationYawHead = turn(living.rotationYawHead, pose.head(), steps);
            living.renderYawOffset = turn(living.renderYawOffset, pose.body(), steps);
            // A swing that finished between snapshots still travels forward through the end of its arc.
            float delta = pose.swing() - living.swingProgress;
            if (delta < 0) delta++;
            living.swingProgress = steps == 1 ? pose.swing() : (living.swingProgress + delta / steps) % 1;
            living.isSwingInProgress = pose.swinging() || living.swingProgress > 0;
        } else if (living.isSwingInProgress) {
            living.swingProgress += 1.0F / 6;
            if (living.swingProgress >= 1) {
                living.swingProgress = 0;
                living.isSwingInProgress = false;
            }
        }
        if (living.hurtTime > 0) living.hurtTime--;
        if (living.deathTime > 0 && living.deathTime < 20) living.deathTime++;
        living.prevLimbSwingAmount = living.limbSwingAmount;
        float speed = (float) Math.min(1, Math.hypot(living.motionX, living.motionZ) * 4);
        living.limbSwingAmount += (speed - living.limbSwingAmount) * 0.4F;
        living.limbSwing += living.limbSwingAmount;
        if (living instanceof EntityChicken chicken) {
            chicken.field_70888_h = chicken.field_70886_e;
            chicken.field_70884_g = chicken.destPos;
            chicken.destPos = chicken.onGround ? Math.max(0, chicken.destPos - 0.3F) : 1;
            chicken.field_70889_i = chicken.onGround ? chicken.field_70889_i * 0.9F : 0.9F;
            chicken.field_70886_e += chicken.field_70889_i * 2;
        }
    }

    private static float turn(float from, float to, int steps) {
        return from + MathHelper.wrapAngleTo180_float(to - from) / steps;
    }

    protected static Entity make(Actor actor, World world) {
        if (actor.player() != null)
            return new EntityOtherPlayerMP(world, new GameProfile(actor.player(), actor.type()));
        if (actor.pose() instanceof Drop drop) {
            var item = Item.getItemById(drop.item());
            if (item == null) return null;
            var entity = display(actor, world, EntityItem.class);
            if (entity == null) entity = new EntityItem(world);
            entity.setEntityItemStack(new ItemStack(item, drop.count(), drop.damage()));
            return entity;
        }
        if (actor.pose() instanceof Arrow) {
            var entity = display(actor, world, EntityArrow.class);
            return entity == null ? new EntityArrow(world) : entity;
        }
        if (actor.pose() instanceof Registered) return display(actor, world, Entity.class);
        if (actor.pose() instanceof SceneFlight flight) return flight.make(world);
        if (actor.pose() instanceof Falling falling) {
            var block = Block.getBlockById(falling.block());
            if (block == null || Block.getIdFromBlock(block) != falling.block()
                || block.hasTileEntity(falling.metadata())) return null;
            return new EntityFallingBlock(world, actor.x(), actor.y(), actor.z(), block, falling.metadata());
        }
        if (actor.pose() instanceof Fuse) return new EntityTNTPrimed(world);
        if (actor.pose() instanceof Orb orb)
            return new EntityXPOrb(world, actor.x(), actor.y(), actor.z(), orb.value());
        if (actor.pose() instanceof Vehicle vehicle) {
            if (EfrBoats.unsupported(vehicle.type())) return null;
            var display = EntityList.createEntityByName(vehicle.type(), world);
            if (!vehicle.material()
                .isEmpty() && EfrBoats.available()) EfrBoats.applyMaterial(display, vehicle.material());
            return display;
        }
        return display(actor, world, EntityLivingBase.class);
    }

    private static <T extends Entity> T display(Actor actor, World world, Class<T> base) {
        var type = EntityList.stringToClassMapping.get(actor.type());
        if (type == null || !base.isAssignableFrom(type) || EntityPlayer.class.isAssignableFrom(type)) return null;
        if (type == EntityItem.class) return base.cast(new EntityItem(world));
        if (type == EntityArrow.class) return base.cast(new EntityArrow(world));
        var proxy = EntityList.createEntityByName(actor.type(), world);
        if (proxy instanceof EntityPainting painting && painting.art == null) painting.art = EnumArt.Kebab;
        return proxy == null || proxy.getClass() != type ? null : base.cast(proxy);
    }
}
