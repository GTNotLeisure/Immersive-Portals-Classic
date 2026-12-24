package dev.immersiveportals.classic.server;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;

import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityLiving;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.server.management.PlayerManager;
import net.minecraftforge.common.DimensionManager;

import dev.immersiveportals.classic.api.PortalFace;
import dev.immersiveportals.classic.api.PortalGroup;
import dev.immersiveportals.classic.api.PortalRegistry;
import dev.immersiveportals.classic.config.PortalConfig;
import dev.immersiveportals.classic.core.math.Plane3D;
import dev.immersiveportals.classic.core.math.Vec3D;
import dev.immersiveportals.classic.core.plan.LoadPlanner;
import dev.immersiveportals.classic.core.portal.PortalFlags;
import dev.immersiveportals.classic.core.portal.PortalSnapshot;
import dev.immersiveportals.classic.net.ColumnPos;
import dev.immersiveportals.classic.net.GroupMessage;
import dev.immersiveportals.classic.net.PortalNetwork;
import dev.immersiveportals.classic.net.SceneAppearance;
import dev.immersiveportals.classic.net.SceneMessage;
import dev.immersiveportals.classic.net.SceneMessage.Actor;
import dev.immersiveportals.classic.net.TerrainMessage;
import dev.immersiveportals.classic.net.TileEventMessage;
import dev.immersiveportals.classic.net.TileEventMessage.Change;
import dev.immersiveportals.classic.travel.EntityArrivalMessage;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;

public class Viewer {

    public interface ClientSettings {

        int ipclassic$requestedDistance();
    }

    public record Crossing(int source, int previous, ColumnPos target, Entity entity, Actor actor, PortalGroup group,
        EntityArrivalMessage motion) {}

    private static final int PLAN_INTERVAL = 10;
    public static final int ACTOR_INTERVAL = SceneMessage.INTERVAL;
    public static final int MOTIONS_PER_TICK = EntityArrivalMessage.MotionBatch.LIMIT;
    private static final int EFFECTS_PER_TICK = 64;
    private static final int RECENT_ARRIVALS = 16;
    private static final int[][] LANDING_OFFSETS = { { 0, 0 }, { -1, 0 }, { 1, 0 }, { 0, -1 }, { 0, 1 }, { -1, -1 },
        { -1, 1 }, { 1, -1 }, { 1, 1 } };
    private static final int[][] ACTOR_SECTIONS = actorSections();
    private int effectTick;
    private int effectCount;
    private int soundCount;
    private int motionTick;
    private int motionCount;
    private long deliveredRevision = -1;
    private long worldRevision;
    private final PortalMelee melee = new PortalMelee();
    private final Map<Integer, SceneAppearance.Sender> appearances = new HashMap<>();
    private final Map<Integer, List<Actor>> displayed = new HashMap<>();
    private final Long2ObjectOpenHashMap<Entity> sceneEntities = new Long2ObjectOpenHashMap<>();
    private final Map<Long, Arrival> arrivals = new LinkedHashMap<>();
    private final Map<ColumnPos, SceneSubscription> subscriptions = new HashMap<>();
    private final Map<ColumnPos, PlannedColumn> wanted = new LinkedHashMap<>();
    private final SceneTickets tickets;
    private final LiveChunks live = new LiveChunks();
    private final Set<ColumnPos> nearExits = new LinkedHashSet<>();
    private final Set<PlannedColumn> missing = new LinkedHashSet<>();
    private List<Focus> plannedExits = List.of();
    private List<ReturnSection> returns = List.of();
    private int selectedLimit;
    private List<PlannedColumn> order = List.of();
    private int nextColumn;
    private int nextVisible;
    private int nextProbe;
    private int visibleColumns;
    private long acquisitionPass;
    private boolean visibleTurn;
    private Map<UUID, PortalGroup> known = Map.of();
    private Landing landing;
    private int dimension;
    private int plannedDistance = -1;
    private int plannedRadius;
    private int plannedLimit;
    private int plannedReach;
    private int plannedDepth;
    private boolean plannedSeamless;
    private long revision = -1;
    private double plannedX;
    private double plannedY;
    private double plannedZ;

    /*
     * Reuse the plan order and focus. Recheck the native watch state at send time.
     */
    private static class PlannedColumn {

        private final ColumnPos pos;
        private final int focus;
        private final boolean landing;
        private final boolean returnOnly;
        private long attempted;
        private SceneSubscription subscription;

        private PlannedColumn(ColumnPos pos, int focus, boolean landing) {
            this(pos, focus, landing, false);
        }

        private PlannedColumn(ColumnPos pos, int focus, boolean landing, boolean returnOnly) {
            this.pos = pos;
            this.focus = focus;
            this.landing = landing;
            this.returnOnly = returnOnly;
        }
    }

    private static class Arrival {

        private final Entity entity;
        private final PortalGroup group;
        private Actor sample;
        private ColumnPos column;
        private int scenes;

        private Arrival(Entity entity, Actor sample, ColumnPos column, PortalGroup group) {
            this.entity = entity;
            this.sample = sample;
            this.column = column;
            this.group = group;
        }

        private ColumnPos column() {
            int x = (int) Math.floor(entity.posX / 16);
            int z = (int) Math.floor(entity.posZ / 16);
            if (column.x() != x || column.z() != z) column = new ColumnPos(entity.dimension, x, z);
            return column;
        }

        private boolean replace(List<Actor> scene, Actor actor) {
            for (int i = 0; i < scene.size(); i++) {
                if (scene.get(i) != sample) continue;
                scene.set(i, actor);
                return true;
            }
            return false;
        }
    }

    private record Focus(ColumnPos center, int radius, int section, Plane3D plane) {

        private Focus(LoadPlanner.Exit exit) {
            this(
                new ColumnPos(
                    Integer.parseInt(exit.dimension()),
                    (int) Math.floor(
                        exit.center()
                            .x())
                        >> 4,
                    (int) Math.floor(
                        exit.center()
                            .z())
                        >> 4),
                exit.radius(),
                Math.max(
                    0,
                    Math.min(
                        15,
                        (int) Math.floor(
                            exit.center()
                                .y())
                            >> 4)),
                exit.plane());
        }

        /** Only defer a column if even its most forward corner is behind the aperture. */
        private boolean behind(int x, int z) {
            if (plane == null) return false;
            var n = plane.normal();
            var origin = plane.point();
            return ((x << 4) + (n.x() > 0 ? 16 : 0) - origin.x()) * n.x() + ((n.y() > 0 ? 256 : 0) - origin.y()) * n.y()
                + ((z << 4) + (n.z() > 0 ? 16 : 0) - origin.z()) * n.z() < -1e-7;
        }
    }

    private record ReturnSection(ColumnPos column, int height) {}

    public List<ColumnPos> exits() {
        var result = new ArrayList<ColumnPos>(plannedExits.size());
        for (var exit : plannedExits) result.add(exit.center());
        return result;
    }

    public Viewer(SceneTickets tickets) {
        this.tickets = tickets;
    }

    public PortalMelee melee() {
        return melee;
    }

    public boolean active() {
        return !known.isEmpty() || landing != null && landing.camera();
    }

    public boolean acceptSound(int tick) {
        resetEffects(tick);
        if (soundCount >= 32) return false;
        soundCount++;
        return true;
    }

    private void resetEffects(int tick) {
        if (effectTick != tick) {
            effectTick = tick;
            effectCount = 0;
            soundCount = 0;
        }
    }

    public boolean acceptEffect(int tick) {
        resetEffects(tick);
        if (effectCount >= EFFECTS_PER_TICK) return false;
        effectCount++;
        return true;
    }

    public boolean wants(ColumnPos column) {
        var planned = wanted.get(column);
        return planned != null && !planned.returnOnly;
    }

    public boolean watches(ColumnPos column) {
        var planned = wanted.get(column);
        return planned != null && !planned.returnOnly && planned.subscription != null;
    }

    public boolean prepared(ColumnPos column, int section) {
        var planned = wanted.get(column);
        return planned != null && !planned.returnOnly
            && planned.subscription != null
            && planned.subscription.prepared(section);
    }

    /*
     * Keep an already delivered one-way entrance out of the new view plan while its destination takes over.
     */
    private record Landing(PortalFace face, int player, int dimension, Vec3D point, int until, boolean camera,
        List<ReturnSection> buffered) {

        private static final int LIFETIME = 240;
        private static final int CAMERA_GRACE = 6;

        private UUID id() {
            return face.group()
                .id();
        }

        private boolean current(EntityPlayerMP traveler, PortalRegistry registry, int now) {
            return until - now > 0 && traveler.dimension == dimension
                && traveler.getEntityId() == player
                && !traveler.isDead
                && PortalConfig.seamlessTravel
                && PortalConfig.prepareDimensions
                && registry.current(face)
                && face.group()
                    .visibleTo(traveler.getUniqueID())
                && traveler.getDistanceSq(point.x(), point.y(), point.z()) <= 64 * 64;
        }

        private boolean inReach(EntityPlayerMP traveler) {
            return traveler.getDistanceSq(point.x(), point.y(), point.z()) <= 8 * 8;
        }

        private Landing observe(int now, boolean active) {
            return new Landing(face, player, dimension, point, active ? now + LIFETIME : until, active, List.of());
        }

        private Focus source(int radius) {
            return source(face, point, radius);
        }

        private static Focus source(PortalFace face, Vec3D point, int radius) {
            var portal = face.portal();
            var warp = portal.warp();
            var surface = warp.inverse()
                .applyPoint(LoadPlanner.closestExitPoint(portal, point));
            var center = LoadPlanner.sectionFocus(surface, portal.normalAt(surface));
            return new Focus(
                new LoadPlanner.Exit(portal.dimension(), center, radius, 1, portal.curved() ? null : portal.plane()));
        }
    }

    protected PortalFace previewFace(EntityPlayerMP player, PortalSnapshot portal) {
        if (!PortalConfig.seamlessTravel || !PortalConfig.prepareDimensions
            || portal == null
            || known.isEmpty()
            || !portal.hasFlag(PortalFlags.VISIBLE)
            || portal.hasFlag(PortalFlags.CLOSING)) return null;
        var registry = PortalRegistry.get(player.worldObj);
        for (var face : registry.facesIn(Integer.parseInt(portal.dimension()), portal.bounds())) {
            if (face.portal() != portal) continue;
            var group = face.group();
            return known.get(group.id()) == group && group.visibleTo(player.getUniqueID()) ? face : null;
        }
        return null;
    }

    protected void arrived(EntityPlayerMP player, PortalSnapshot portal) {
        retireLanding(player);
        var face = previewFace(player, portal);
        if (face == null || face.group()
            .twoWay()) return;
        var point = new Vec3D(player.posX, player.posY, player.posZ);
        List<ReturnSection> buffered = List.of();
        if (!returns.isEmpty() && face.group()
            .dimension() != player.dimension) {
            var source = Landing.source(face, point, 1);
            var center = source.center();
            for (var section : returns) {
                var pos = section.column();
                if (pos.dimension() != center.dimension() || Math.abs(pos.x() - center.x()) > 1
                    || Math.abs(pos.z() - center.z()) > 1
                    || Math.abs(section.height() - source.section()) > 1) continue;
                var planned = wanted.get(pos);
                if (planned == null || !planned.returnOnly || planned.subscription == null) continue;
                if (buffered.isEmpty()) buffered = new ArrayList<>();
                buffered.add(section);
            }
        }
        landing = new Landing(
            face,
            player.getEntityId(),
            player.dimension,
            point,
            player.mcServer.getTickCounter() + Landing.LIFETIME,
            false,
            buffered);
    }

    protected void camera(EntityPlayerMP player, UUID entrance, boolean observing) {
        var current = landing;
        if (current == null || !current.face()
            .portal()
            .id()
            .equals(entrance) || !observing && !current.camera()) return;
        int now = player.mcServer.getTickCounter();
        if (!current.current(player, PortalRegistry.get(player.worldObj), now) || observing && !current.inReach(player))
            return;
        if (observing != current.camera()) plannedDistance = -1;
        landing = current.observe(now, observing);
    }

    private void retireLanding(EntityPlayerMP player) {
        if (landing == null) return;
        if (landing.camera() || !landing.buffered()
            .isEmpty()) plannedDistance = -1;
        var id = landing.id();
        landing = null;
        if (!known.containsKey(id)) PortalNetwork.send(new GroupMessage(id), player);
    }

    protected void relocate(EntityPlayerMP player, PortalGroup group) {
        Vec3D focus = null;
        if (group != null && group.twoWay()
            && known.get(group.id()) == group
            && group.visibleTo(player.getUniqueID())) {
            var eye = new Vec3D(player.posX, player.posY + player.getEyeHeight(), player.posZ);
            for (var face : PortalRegistry.get(player.worldObj)
                .faces(group)) {
                var portal = face.portal();
                if (!portal.hasFlag(PortalFlags.VISIBLE) || !portal.dimension()
                    .equals(portal.targetDimension())
                    || !portal.withinDistance(eye, Math.min(16, PortalConfig.viewDistance))
                    || !LoadPlanner.watches(portal, eye)) continue;
                focus = LoadPlanner.streamingFocus(
                    portal,
                    portal.warp()
                        .applyPoint(eye));
                break;
            }
        }
        /*
         * Recompute admission against every visible exit before any retained column can outlive this tick.
         */
        if (live.relocate(player, focus)) plannedDistance = -1;
    }

    private boolean anticipating(PortalGroup group, ColumnPos column) {
        return group != null && known.get(group.id()) == group && wants(column);
    }

    protected int remainingMotions(int tick) {
        return motionTick == tick ? MOTIONS_PER_TICK - motionCount : MOTIONS_PER_TICK;
    }

    public boolean acceptMotion(EntityPlayerMP player, PortalGroup group, Entity entity, ColumnPos column,
        EntityArrivalMessage motion) {
        return motion != null && acceptSample(player, group, entity, column, () -> motion);
    }

    protected boolean acceptSample(EntityPlayerMP player, PortalGroup group, Entity entity, ColumnPos column,
        Supplier<EntityArrivalMessage> sample) {
        int now = player.mcServer.getTickCounter();
        if (motionTick != now) {
            motionTick = now;
            motionCount = 0;
        }
        if (motionCount >= MOTIONS_PER_TICK || group == null
            || known.get(group.id()) != group
            || self(player, entity)
            || entity.dimension != column.dimension()
            || !displays(entity, column) && !EntityArrivalMessage.tracks(player, entity)) return false;
        var motion = sample.get();
        if (motion == null || !motion.current(entity)) return false;
        motionCount++;
        if (entity instanceof EntityLiving mob) melee.moved(mob, motion.actor(), motion.start(), now);
        return true;
    }

    private static boolean self(EntityPlayerMP player, Entity entity) {
        return entity == player || entity instanceof EntityPlayer && player.getUniqueID()
            .equals(entity.getUniqueID());
    }

    private boolean displays(Entity entity, ColumnPos column) {
        long key = actorKey(column.dimension(), entity.getEntityId());
        return sceneEntities.get(key) == entity && (watches(column) || wants(column) && arrivals.containsKey(key));
    }

    public void crossing(EntityPlayerMP player, int source, int previous, ColumnPos target, Entity entity,
        Actor actor) {
        crossing(player, new Crossing(source, previous, target, entity, actor, null, null), false);
    }

    public boolean crossing(EntityPlayerMP player, Crossing crossing, boolean nativeSource) {
        int source = crossing.source(), previous = crossing.previous();
        var target = crossing.target();
        var entity = crossing.entity();
        var actor = crossing.actor();
        var group = crossing.group();
        var motion = crossing.motion();
        var old = displayed.get(source);
        boolean retire = old != null && old.removeIf(prior -> prior.id() == previous);
        var scene = actor != null && !self(player, entity) && (watches(target) || anticipating(group, target))
            ? displayed.computeIfAbsent(target.dimension(), ignored -> new ArrayList<>())
            : null;
        if (scene != null) scene.removeIf(prior -> prior.id() == actor.id());
        if (retire) {
            sceneEntities.remove(actorKey(source, previous));
            arrivals.remove(actorKey(source, previous));
            var sender = appearances.get(source);
            if (sender != null) sender.forget(previous);
        }
        if (scene == null) {
            boolean live = motion != null && acceptMotion(player, group, entity, target, motion);
            if (live) PortalNetwork.send(motion, player);
            if (retire) EntityArrivalMessage.scene(player, source, previous, null, List.of());
            return live;
        }
        var sender = appearances.computeIfAbsent(actor.dimension(), ignored -> new SceneAppearance.Sender());
        if (scene.size() >= SceneMessage.LIMIT) {
            var evicted = scene.remove(scene.size() - 1);
            sceneEntities.remove(actorKey(evicted.dimension(), evicted.id()));
            sender.forget(evicted.id());
            arrivals.remove(actorKey(evicted.dimension(), evicted.id()));
            melee.forget(evicted);
            EntityArrivalMessage.scene(player, actor.dimension(), evicted.id(), null, List.of());
        }
        scene.add(0, actor);
        sceneEntities.put(actorKey(actor.dimension(), actor.id()), entity);
        if (entity instanceof EntityLiving mob) melee.arrived(mob, actor);
        /**
         * Direct position changes and external pushes can move an entity without updating its velocity.
         */
        arrivals.put(actorKey(actor.dimension(), actor.id()), new Arrival(entity, actor, target, group));
        if (arrivals.size() > RECENT_ARRIVALS) arrivals.remove(
            arrivals.keySet()
                .iterator()
                .next());
        boolean sendStep = motion != null && acceptMotion(player, group, entity, target, motion);
        EntityArrivalMessage.scene(
            player,
            source,
            retire || nativeSource ? previous : -1,
            actor,
            links(actor, scene),
            sender.arrival(entity),
            sendStep ? motion : null,
            nativeSource);
        return sendStep;
    }

    private static List<Actor> links(Actor actor, List<Actor> scene) {
        if (!(actor.pose() instanceof SceneMessage.Living pose) || pose.vehicle() < 0 && pose.holder() < 0)
            return List.of();
        var links = new ArrayList<Actor>(2);
        for (var member : scene) {
            if (member.id() == pose.vehicle() || member.id() == pose.holder()) links.add(member);
        }
        return links;
    }

    private void discardUnloaded(EntityPlayerMP player) {
        worldRevision = tickets.worldRevision();
        arrivals.clear();
        List<ColumnPos> removed = null;
        for (var iterator = subscriptions.entrySet()
            .iterator(); iterator.hasNext();) {
            var entry = iterator.next();
            var pos = entry.getKey();
            var column = entry.getValue()
                .column();
            if (tickets.isLive(column.chunk().worldObj)) continue;
            var planned = wanted.get(pos);
            if (planned != null) planned.subscription = null;
            tickets.release(column);
            iterator.remove();
            if (removed == null) removed = new ArrayList<>();
            removed.add(pos);
            displayed.remove(pos.dimension());
            appearances.remove(pos.dimension());
        }
        displayed.keySet()
            .removeIf(dim -> !tickets.isLive(DimensionManager.getWorld(dim)));
        sceneEntities.values()
            .removeIf(entity -> !displayed.containsKey(entity.dimension) || !tickets.isLive(entity.worldObj));
        appearances.keySet()
            .retainAll(displayed.keySet());
        deliveredRevision = -1;
        melee.clear();
        if (removed == null) return;
        revision = -1;
        plannedExits = List.of();
        sendForget(player, removed);
    }

    private static void sendForget(EntityPlayerMP player, List<ColumnPos> removed) {
        final int batch = 2048;
        for (int from = 0; from < removed.size(); from += batch) {
            int to = Math.min(removed.size(), from + batch);
            PortalNetwork.send(TerrainMessage.forgetColumns(removed.subList(from, to)), player);
        }
    }

    public void tick(EntityPlayerMP player, PortalRegistry registry, int now, boolean nether) {
        if (landing != null) {
            int source = landing.face()
                .group()
                .dimension();
            if (!landing.current(player, registry, now) || source == -1 && !nether
                || !DimensionManager.isDimensionRegistered(source)) retireLanding(player);
            else if (landing.camera() && !landing.inReach(player) || !landing.buffered()
                .isEmpty() && landing.until() - now <= Landing.LIFETIME - Landing.CAMERA_GRACE) {
                    landing = landing.observe(now, false);
                    plannedDistance = -1;
                }
        }
        if (worldRevision != tickets.worldRevision()) discardUnloaded(player);
        int staggered = now + player.getEntityId();
        int distance = player.mcServer.getConfigurationManager()
            .getViewDistance();
        int radius = Math.max(1, Math.min(distance, PortalConfig.remoteRadius));
        if (player.playerNetServerHandler instanceof ClientSettings client) {
            int requested = client.ipclassic$requestedDistance();
            if (requested > 0) radius = Math.min(radius, requested);
        }
        if (live.bind(player) || revision != registry.revision()
            || dimension != player.dimension
            || plannedDistance != distance
            || plannedRadius != radius
            || plannedLimit != PortalConfig.maxChunks
            || plannedReach != PortalConfig.viewDistance
            || plannedDepth != PortalConfig.maxDepth
            || plannedSeamless != PortalConfig.seamlessTravel
            || staggered % PLAN_INTERVAL == 0
            || Math.abs(plannedX - player.posX) >= 16
            || Math.abs(plannedY - player.posY) >= 16
            || Math.abs(plannedZ - player.posZ) >= 16) {
            plannedX = player.posX;
            plannedY = player.posY;
            plannedZ = player.posZ;
            plannedDistance = distance;
            plannedRadius = radius;
            plannedLimit = PortalConfig.maxChunks;
            plannedReach = PortalConfig.viewDistance;
            plannedDepth = PortalConfig.maxDepth;
            plannedSeamless = PortalConfig.seamlessTravel;
            plan(player, registry, nether);
            revision = registry.revision();
            dimension = player.dimension;
        }
        if (wanted.isEmpty()) {
            arrivals.clear();
            displayed.clear();
            sceneEntities.clear();
            appearances.clear();
            melee.clear();
            return;
        }
        deliver(player);
        sendTileEvents(player);
        if (staggered % ACTOR_INTERVAL == 0) {
            melee.begin(now);
            sendScenes(player);
        } else if (!arrivals.isEmpty()) followArrivals(player, Math.floorMod(staggered, ACTOR_INTERVAL));
    }

    private void plan(EntityPlayerMP player, PortalRegistry registry, boolean nether) {
        Map<UUID, PortalGroup> visible = new LinkedHashMap<>();
        var exits = new LinkedHashSet<Focus>();
        boolean reused = false;
        if (!registry.groups()
            .isEmpty()) {
            var eye = new Vec3D(player.posX, player.posY + player.getEyeHeight(), player.posZ);
            var view = new LoadPlanner.Viewer(
                Integer.toString(player.dimension),
                eye,
                (PortalConfig.viewDistance + 15) / 16,
                PortalConfig.viewDistance);
            // The subscription budget applies after deduplication and exclusion of live client columns.
            int candidates = Math.max(32, Math.min(256, PortalConfig.maxChunks));
            var settings = new LoadPlanner.Settings(
                PortalConfig.maxDepth,
                plannedRadius,
                Math.min(plannedRadius, 3),
                candidates,
                view.reachBlocks(),
                PortalConfig.viewDistance);
            var source = registry.source(player.getUniqueID(), group -> visible.put(group.id(), group));
            int[] visits = { 0 };
            LoadPlanner.visitExits(view, source, settings, entry -> {
                var focus = new Focus(entry);
                int dim = focus.center()
                    .dimension();
                if ((dim != -1 || nether) && DimensionManager.isDimensionRegistered(dim)) exits.add(focus);
                return ++visits[0] < candidates;
            });
            if (landing != null && landing.camera()) exits.add(landing.source(plannedRadius));
            var ordered = List.copyOf(exits);
            List<PortalFace> adjacent = PortalConfig.seamlessTravel && !ordered.isEmpty()
                ? registry.nearby(player.dimension, eye, 16)
                : List.of();
            var sourceTiles = returnTiles(player, eye, adjacent, visible, nether);
            if (landing != null && !landing.buffered()
                .isEmpty()) {
                var staged = new ArrayList<>(landing.buffered());
                staged.addAll(sourceTiles);
                sourceTiles = staged;
            }
            // Cross-dimension tickets only depend on the exit columns. A stationary viewer can reuse the order
            // while a nearby same-world exit must still react to normal PlayerManager watch changes.
            reused = dimension == player.dimension && selectedLimit == PortalConfig.maxChunks
                && plannedExits.equals(ordered)
                && returns.equals(sourceTiles)
                && nearExits.isEmpty();
            if (reused) {
                for (var focus : ordered) if (focus.center()
                    .dimension() == player.dimension) {
                        reused = false;
                        break;
                    }
            }
            if (!reused) {
                resetSelection();
                plannedExits = ordered;
                returns = sourceTiles;
                select(player, ordered);
            }
            if (!reused && PortalConfig.seamlessTravel && !wanted.isEmpty()) {
                for (var face : adjacent) {
                    var portal = face.portal();
                    if (!visible.containsKey(
                        face.group()
                            .id())
                        || !portal.hasFlag(PortalFlags.VISIBLE)
                        || !LoadPlanner.watches(portal, eye)
                        || !portal.dimension()
                            .equals(portal.targetDimension()))
                        continue;
                    var point = LoadPlanner.streamingFocus(
                        portal,
                        portal.warp()
                            .applyPoint(eye));
                    int x = (int) Math.floor(point.x()) >> 4;
                    int z = (int) Math.floor(point.z()) >> 4;
                    for (var planned : wanted.values()) {
                        if (planned.returnOnly) continue;
                        var pos = planned.pos;
                        if (pos.dimension() == player.dimension && Math.abs(pos.x() - x) <= 2
                            && Math.abs(pos.z() - z) <= 2) {
                            nearExits.add(pos);
                        }
                    }
                }
            }
        } else resetSelection();
        if (!reused) {
            deliveredRevision = -1;
            live.retain(nearExits);
            order = List.copyOf(wanted.values());
        }
        if (dimension != player.dimension || nextColumn >= order.size()) nextColumn = 0;
        if (dimension != player.dimension || nextVisible >= visibleColumns) nextVisible = 0;
        if (landing != null && visible.containsKey(landing.id())
            && visible.get(landing.id()) != landing.face()
                .group())
            landing = null;
        for (var entry : visible.entrySet()) {
            if (known.get(entry.getKey()) != entry.getValue())
                PortalNetwork.send(new GroupMessage(entry.getValue()), player);
        }
        for (var id : known.keySet()) {
            if (!visible.containsKey(id) && (landing == null || !landing.id()
                .equals(id))) PortalNetwork.send(new GroupMessage(id), player);
        }
        known = visible;
        if (reused) return;
        for (var planned : order) {
            planned.subscription = subscriptions.get(planned.pos);
            if (planned.subscription == null) missing.add(planned);
        }
        var iterator = subscriptions.entrySet()
            .iterator();
        List<ColumnPos> removed = null;
        while (iterator.hasNext()) {
            var entry = iterator.next();
            var pos = entry.getKey();
            if (wanted.containsKey(pos)) continue;
            boolean arrival = PortalConfig.seamlessTravel && dimension != player.dimension
                && LiveChunks.inView(player, pos);
            tickets.release(
                entry.getValue()
                    .column(),
                arrival);
            iterator.remove();
            if (removed == null) removed = new ArrayList<>();
            removed.add(pos);
        }
        if (removed != null) sendForget(player, removed);
    }

    private void resetSelection() {
        plannedExits = List.of();
        returns = List.of();
        selectedLimit = PortalConfig.maxChunks;
        visibleColumns = 0;
        nearExits.clear();
        wanted.clear();
        order = List.of();
        missing.clear();
    }

    /*
     * A returning camera needs tile descriptions before the source world is unloaded. Only mirror delivered columns.
     */
    private static List<ReturnSection> returnTiles(EntityPlayerMP player, Vec3D eye, List<PortalFace> adjacent,
        Map<UUID, PortalGroup> visible, boolean nether) {
        if (!PortalConfig.prepareDimensions || adjacent.isEmpty()) return List.of();
        PortalSnapshot nearest = null;
        boolean oneWay = false;
        double limit = Math.min(16, PortalConfig.viewDistance);
        for (var face : adjacent) {
            var group = face.group();
            var portal = face.portal();
            if (visible.get(group.id()) != group || !portal.hasFlag(PortalFlags.VISIBLE | PortalFlags.TELEPORTABLE)
                || portal.hasFlag(PortalFlags.CLOSING)
                || portal.dimension()
                    .equals(portal.targetDimension())
                || !nether && "-1".equals(portal.targetDimension())
                || !LoadPlanner.watches(portal, eye)) continue;
            double distance = portal.distanceTo(eye);
            if (distance > limit) continue;
            limit = distance;
            nearest = portal;
            oneWay = !group.twoWay();
        }
        if (nearest == null) return List.of();
        var warp = nearest.warp();
        var point = warp.inverse()
            .applyPoint(LoadPlanner.closestExitPoint(nearest, warp.applyPoint(eye)));
        var entry = LoadPlanner.sectionFocus(point, nearest.normalAt(point));
        int cx = (int) Math.floor(entry.x()) >> 4, cz = (int) Math.floor(entry.z()) >> 4;
        int height = (int) Math.floor(entry.y()) >> 4;
        var world = player.getServerForPlayer();
        var manager = world.getPlayerManager();
        List<ReturnSection> result = null;
        for (var offset : LANDING_OFFSETS) {
            int x = cx + offset[0], z = cz + offset[1];
            if (!world.theChunkProviderServer.chunkExists(x, z) || !manager.isPlayerWatchingChunk(player, x, z))
                continue;
            boolean camera = oneWay && limit <= 8
                && Math.abs((x << 4) + 8 - entry.x()) <= 13
                && Math.abs((z << 4) + 8 - entry.z()) <= 13;
            if (!camera && !hasReturnTile(player, x, height, z)) continue;
            if (result == null) result = new ArrayList<>();
            result.add(new ReturnSection(new ColumnPos(player.dimension, x, z), Math.max(0, Math.min(15, height))));
        }
        return result == null ? List.of() : result;
    }

    private static boolean hasReturnTile(EntityPlayerMP player, int x, int height, int z) {
        var world = player.getServerForPlayer();
        for (var tile : world.getChunkFromChunkCoords(x, z).chunkTileEntityMap.values()) {
            if (Math.abs((tile.yCoord >> 4) - height) <= 1 && !tile.isInvalid() && tile.getWorldObj() == world)
                return true;
        }
        return false;
    }

    private void select(EntityPlayerMP player, List<Focus> exits) {
        if (exits.isEmpty() && returns.isEmpty()) return;
        var local = player.getServerForPlayer()
            .getPlayerManager();
        var deferred = new LinkedHashMap<ColumnPos, Integer>();
        /*
         * Interleave all exits. The native landing batch checks the four cardinal neighbors before diagonals.
         */
        for (var offset : LANDING_OFFSETS) {
            if (selectOffset(player, local, exits, deferred, offset[0], offset[1])) return;
        }
        for (var section : returns) {
            var pos = section.column();
            wanted.putIfAbsent(pos, new PlannedColumn(pos, section.height(), true, true));
            visibleColumns = wanted.size();
            if (wanted.size() == selectedLimit) return;
        }
        for (int ring = 2; ring <= plannedRadius; ring++) {
            for (int dx = -ring; dx <= ring; dx++) {
                int stride = Math.abs(dx) == ring ? 1 : 2 * ring;
                for (int dz = -ring; dz <= ring; dz += stride) {
                    if (selectOffset(player, local, exits, deferred, dx, dz)) return;
                }
            }
        }
        for (var entry : deferred.entrySet()) {
            wanted.put(entry.getKey(), new PlannedColumn(entry.getKey(), entry.getValue(), false));
            if (wanted.size() == selectedLimit) return;
        }
    }

    private boolean selectOffset(EntityPlayerMP player, PlayerManager local, List<Focus> exits,
        Map<ColumnPos, Integer> deferred, int dx, int dz) {
        int squared = dx * dx + dz * dz;
        int ring = Math.max(Math.abs(dx), Math.abs(dz));
        boolean landing = ring <= 1;
        for (Focus exit : exits) {
            if (squared > exit.radius() * exit.radius()) continue;
            var center = exit.center();
            int x = center.x() + dx;
            int z = center.z() + dz;
            var pos = new ColumnPos(center.dimension(), x, z);
            if (wanted.containsKey(pos)) continue;
            if (pos.dimension() == player.dimension && local.isPlayerWatchingChunk(player, x, z)
                && (!live.owns(pos) || LiveChunks.inView(player, pos))) continue;
            if (ring > 2 && exit.behind(x, z)) {
                deferred.putIfAbsent(pos, exit.section());
                continue;
            }
            deferred.remove(pos);
            wanted.put(pos, new PlannedColumn(pos, exit.section(), landing));
            if (landing) visibleColumns = wanted.size();
            if (wanted.size() == selectedLimit) return true;
        }
        return false;
    }

    private boolean acquire(PlannedColumn planned) {
        if (planned == null || planned.subscription != null || planned.attempted == acquisitionPass) return false;
        planned.attempted = acquisitionPass;
        if (planned.returnOnly) {
            var world = tickets.liveWorld(planned.pos.dimension());
            if (world == null || !world.theChunkProviderServer.chunkExists(planned.pos.x(), planned.pos.z()))
                return false;
        }
        var column = tickets.acquireForView(planned.pos);
        if (column == null) return false;
        /*
         * A Forge chunk callback can invalidate the plan before the ticket returns.
         */
        if (wanted.get(planned.pos) != planned || !tickets.isLive(column.chunk().worldObj)) {
            tickets.release(column);
            return false;
        }
        planned.subscription = new SceneSubscription(column);
        subscriptions.put(planned.pos, planned.subscription);
        return true;
    }

    private void deliver(EntityPlayerMP player) {
        if (missing.isEmpty() && nearExits.isEmpty() && deliveredRevision == tickets.changes()) return;
        long remaining = tickets.streamingTime();
        if (remaining <= 0) return;
        long start = System.nanoTime();
        try {
            if (remaining == Long.MAX_VALUE) deliver(player, Long.MAX_VALUE, Long.MAX_VALUE);
            else deliver(player, start + remaining / 2, start + remaining);
        } finally {
            tickets.chargeStreaming(System.nanoTime() - start);
        }
    }

    private void deliver(EntityPlayerMP player, long acquireUntil, long deadline) {
        int budget = PortalConfig.sectionsPerTick;
        int allowance = budget == 1 ? (visibleTurn ? 0 : 1) : budget / 2;
        int window = Math.max(32, budget * 2);
        var plan = order;
        acquisitionPass++;
        int acquisitions = acquireLandings(Math.max(1, allowance), window, acquireUntil);
        if (order != plan) return;
        /*
         * Send resident terrain after local watches claim it and before background generation.
         */
        int sent = acquisitions > 0 && nearExits.isEmpty() ? sendVisible(player, allowance, acquireUntil) : 0;
        if (order != plan) return;
        if (!missing.isEmpty() && acquisitions < budget) {
            acquisitions = acquireRemaining(acquisitions, budget, window, acquireUntil);
            if (order != plan) return;
        }
        if (!nearExits.isEmpty()) live.prepare(nearExits, subscriptions);
        if (order != plan) return;
        long revision = tickets.changes();
        if (acquisitions == 0 && deliveredRevision == revision) return;
        deliveredRevision = -1;

        /*
         * Reserve at least half the send budget for ordinary round-robin updates. A budget of one alternates.
         */
        if (budget == 1) visibleTurn = !visibleTurn;
        if (sent == 0 && allowance > 0) {
            long visibleUntil = deadline == Long.MAX_VALUE ? deadline
                : deadline - Math.max(0, deadline - System.nanoTime()) / 2;
            sent = sendVisible(player, allowance, visibleUntil);
            if (order != plan) return;
        }
        budget -= sent;

        // A busy machine in the first column must not starve other columns of initial terrain or updates.
        int idle = 0;
        while (budget > 0 && idle < order.size()) {
            var planned = order.get(nextColumn);
            nextColumn = (nextColumn + 1) % order.size();
            var sub = planned.subscription;
            if (sub != null && !live.owns(planned.pos)
                && (planned.returnOnly ? sub.sendVisible(player, planned.focus)
                    : sub.sendNext(player, planned.focus))) {
                budget--;
                idle = 0;
                if (order != plan || System.nanoTime() >= deadline) break;
            } else {
                idle++;
            }
        }
        if (order == plan && idle == order.size()) deliveredRevision = revision;
    }

    private int acquireLandings(int allowance, int window, long until) {
        if (missing.isEmpty() || visibleColumns == 0) return 0;
        var plan = order;
        int acquisitions = 0;
        for (var iterator = missing.iterator(); iterator.hasNext() && window-- > 0;) {
            var planned = iterator.next();
            if (!planned.landing) break;
            var pos = planned.pos;
            var world = tickets.liveWorld(pos.dimension());
            if (world == null || !world.theChunkProviderServer.chunkExists(pos.x(), pos.z())) continue;
            if (acquire(planned)) {
                iterator.remove();
                if (++acquisitions == allowance) break;
            }
            if (order != plan || System.nanoTime() >= until) break;
        }
        return acquisitions;
    }

    private int acquireRemaining(int acquired, int budget, int window, long until) {
        var plan = order;
        var completed = tickets.completed();
        for (int i = 0; i < completed.size() && acquired < budget; i++) {
            if (acquired != 0 && System.nanoTime() >= until) return acquired;
            var planned = wanted.get(completed.get(i));
            if (acquire(planned)) {
                missing.remove(planned);
                acquired++;
            }
            if (order != plan) return acquired;
        }
        var pending = missing.iterator();
        for (int i = 0; i < window && pending.hasNext() && acquired < budget; i++) {
            if ((acquired != 0 || i > 0) && System.nanoTime() >= until) return acquired;
            if (acquire(pending.next())) {
                pending.remove();
                acquired++;
            }
            if (order != plan) return acquired;
        }
        /*
         * A cold exit at the head must not strand resident columns farther back. Probe a bounded rotating window.
         */
        if (!pending.hasNext() || acquired == budget || System.nanoTime() >= until) return acquired;
        int probes = Math.min(order.size(), window * 2);
        for (int i = 0; i < probes && acquired < budget; i++) {
            if (nextProbe >= order.size()) nextProbe = 0;
            var planned = order.get(nextProbe++);
            if (acquire(planned)) {
                missing.remove(planned);
                acquired++;
            }
            if (order != plan || System.nanoTime() >= until) break;
        }
        return acquired;
    }

    private int sendVisible(EntityPlayerMP player, int allowance, long until) {
        var plan = order;
        int sent = 0;
        for (int i = 0; i < visibleColumns && sent < allowance; i++) {
            var planned = order.get(nextVisible);
            nextVisible = (nextVisible + 1) % visibleColumns;
            var sub = planned.subscription;
            if (sub != null && !live.owns(planned.pos) && sub.sendVisible(player, planned.focus)) {
                sent++;
                if (order != plan || System.nanoTime() >= until) break;
            }
        }
        return sent;
    }

    private void sendTileEvents(EntityPlayerMP player) {
        var events = tickets.tileEvents();
        if (events.isEmpty()) return;
        List<Change> batch = null;
        for (var event : events) {
            if (!subscriptions.containsKey(event.column())) continue;
            if (batch == null) batch = new ArrayList<>();
            batch.add(event);
        }
        if (batch != null) PortalNetwork.send(new TileEventMessage(batch), player);
    }

    private static long actorKey(int dimension, int id) {
        return (long) dimension << 32 | (id & 0xFFFFFFFFL);
    }

    private void retireArrival(EntityPlayerMP player, Arrival arrival, List<Actor> scene) {
        var sample = arrival.sample;
        long key = actorKey(sample.dimension(), sample.id());
        if (sceneEntities.get(key) != arrival.entity) return;
        sceneEntities.remove(key);
        if (scene == null || !scene.remove(sample)) return;
        var sender = appearances.get(sample.dimension());
        if (sender != null) sender.forget(sample.id());
        melee.forget(sample);
        EntityArrivalMessage.scene(player, sample.dimension(), sample.id(), null, List.of());
    }

    private void followArrivals(EntityPlayerMP player, int phase) {
        boolean full = phase == 0;
        for (var iterator = arrivals.entrySet()
            .iterator(); iterator.hasNext();) {
            var entry = iterator.next();
            var arrival = entry.getValue();
            /**
             * One midpoint sample bridges the change from per-tick movement to regular scene updates.
             */
            boolean last = arrival.scenes == SceneMessage.ARRIVAL_SCENES;
            if (last && !full && phase != ACTOR_INTERVAL / 2) continue;
            var previous = arrival.sample;
            int dim = previous.dimension();
            var world = DimensionManager.getWorld(dim);
            var entity = world == null ? null : world.getEntityByID(previous.id());
            var scene = displayed.get(dim);
            if (entity != arrival.entity || entity.isDead
                || entity.worldObj != world
                || entity.dimension != dim
                || self(player, entity)
                || scene == null
                || !watches(arrival.column()) && (last || !anticipating(arrival.group, arrival.column()))) {
                if (!full) retireArrival(player, arrival, scene);
                iterator.remove();
                continue;
            }
            if (!full && entity.posX == previous.x() && entity.posY == previous.y() && entity.posZ == previous.z())
                continue;
            var actor = Actor.visible(entity);
            if (actor == null || !actor.type()
                .equals(previous.type())
                || actor.pose()
                    .getClass()
                    != previous.pose()
                        .getClass()) {
                if (!full) retireArrival(player, arrival, scene);
                iterator.remove();
                continue;
            }
            if (full) {
                if (sceneEntities.putIfAbsent(
                    entry.getKey()
                        .longValue(),
                    entity) == null) {
                    scene.add(actor);
                    if (entity instanceof EntityLiving mob) melee.sent(mob, actor);
                }
                if (last) {
                    iterator.remove();
                    continue;
                }
                arrival.scenes++;
            } else {
                if (!arrival.replace(scene, actor)) {
                    iterator.remove();
                    continue;
                }
                /*
                 * Follow-up packets belong to the same arrival path between full scenes.
                 */
                if (entity instanceof EntityLiving mob) melee.sent(mob, actor);
                EntityArrivalMessage.scene(player, dim, -1, actor, links(actor, scene));
            }
            arrival.sample = actor;
        }
    }

    private static int[][] actorSections() {
        var sections = new int[16][16];
        for (int focus = 0; focus < sections.length; focus++) {
            int mask = 0xffff;
            for (int i = 0; i < sections[focus].length; i++) {
                int y = SceneSubscription.closest(focus, mask);
                sections[focus][i] = y;
                mask &= ~(1 << y);
            }
        }
        return sections;
    }

    private void sampleActors(EntityPlayerMP player, boolean near) {
        int count = near ? visibleColumns : order.size();
        int dimension = 0;
        List<Actor> actors = null;
        for (int i = 0; i < count; i++) {
            var planned = order.get(i);
            if (planned.subscription == null || planned.returnOnly) continue;
            if (actors == null || dimension != planned.pos.dimension()) {
                dimension = planned.pos.dimension();
                actors = displayed.computeIfAbsent(dimension, ignored -> new ArrayList<>());
            }
            if (actors.size() >= SceneMessage.LIMIT) continue;
            int immediate = i < visibleColumns ? Integer.bitCount(SceneSubscription.nearby(planned.focus)) : 0;
            sampleActors(player, planned, actors, near ? 0 : immediate, near ? immediate : 16);
        }
    }

    private void sampleActors(EntityPlayerMP player, PlannedColumn planned, List<Actor> list, int start, int end) {
        var pos = planned.pos;
        var chunk = planned.subscription.column()
            .chunk();
        var sections = ACTOR_SECTIONS[planned.focus];
        for (int i = start; i < end; i++) {
            var section = chunk.entityLists[sections[i]];
            if (section.isEmpty()) continue;
            for (Object value : section) {
                if (!(value instanceof Entity entity) || self(player, entity)
                    || entity.isDead
                    || entity.worldObj != chunk.worldObj
                    || entity.dimension != pos.dimension()
                    || (int) Math.floor(entity.posX / 16) != pos.x()
                    || (int) Math.floor(entity.posZ / 16) != pos.z()) continue;
                long key = actorKey(pos.dimension(), entity.getEntityId());
                if (sceneEntities.containsKey(key)) continue;
                var actor = Actor.visible(entity);
                if (actor == null) continue;
                sceneEntities.put(key, entity);
                list.add(actor);
                if (entity instanceof EntityLiving mob) melee.sent(mob, actor);
                if (list.size() >= SceneMessage.LIMIT) return;
            }
        }
    }

    private void sendScenes(EntityPlayerMP player) {
        sceneEntities.clear();
        for (var actors : displayed.values()) actors.clear();
        if (!arrivals.isEmpty()) followArrivals(player, 0);
        sampleActors(player, true);
        sampleActors(player, false);
        displayed.keySet()
            .removeIf(dim -> !hasDimension(dim));
        appearances.keySet()
            .retainAll(displayed.keySet());
        displayed.forEach((dim, list) -> {
            var world = DimensionManager.getWorld(dim);
            if (world != null) PortalNetwork.send(
                new SceneMessage(
                    world,
                    list,
                    this::watches,
                    appearances.computeIfAbsent(dim, ignored -> new SceneAppearance.Sender())),
                player);
        });
    }

    private boolean hasDimension(int dimension) {
        for (var exit : plannedExits) if (exit.center()
            .dimension() == dimension) return true;
        return false;
    }

    /**
     * Retire watches in the source world while keeping remote terrain available during handoff.
     */
    public void leaveWorld() {
        arrivals.clear();
        melee.clear();
        live.close();
        nearExits.clear();
    }

    public void close() {
        leaveWorld();
        landing = null;
        appearances.clear();
        displayed.clear();
        sceneEntities.clear();
        for (var sub : subscriptions.values()) tickets.release(sub.column());
        subscriptions.clear();
        resetSelection();
        nextColumn = nextVisible = nextProbe = 0;
        known = Map.of();
    }
}
