package dev.immersiveportals.classic.travel;

import java.util.ArrayList;
import java.util.List;

import net.minecraft.entity.Entity;
import net.minecraft.entity.SharedMonsterAttributes;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.network.play.server.S09PacketHeldItemChange;
import net.minecraft.network.play.server.S1FPacketSetExperience;
import net.minecraft.network.play.server.S20PacketEntityProperties;
import net.minecraft.network.play.server.S26PacketMapChunkBulk;
import net.minecraft.network.play.server.S39PacketPlayerAbilities;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.management.PlayerManager;
import net.minecraft.stats.AchievementList;
import net.minecraft.util.MathHelper;
import net.minecraft.world.Teleporter;
import net.minecraft.world.WorldServer;
import net.minecraft.world.chunk.Chunk;

import dev.immersiveportals.classic.ImmersivePortals;
import dev.immersiveportals.classic.api.PortalStructure.Cell;
import dev.immersiveportals.classic.compat.HodgepodgeChunks;
import dev.immersiveportals.classic.config.PortalConfig;
import dev.immersiveportals.classic.core.math.Vec3D;
import dev.immersiveportals.classic.core.portal.PortalFlags;
import dev.immersiveportals.classic.core.portal.PortalSnapshot;
import dev.immersiveportals.classic.net.ColumnPos;
import dev.immersiveportals.classic.net.PortalNetwork;
import dev.immersiveportals.classic.server.LiveChunks;
import dev.immersiveportals.classic.server.PortalMenuTravel;

public class PortalTeleporter extends Teleporter {

    public interface Delivery {

        void ipclassic$paceColumns(int tick, int dimension, int chunkX, int chunkZ);
    }

    private static final boolean DEBUG = Boolean.getBoolean("ipclassic.debugTransfer");
    private static PortalTeleporter transfer;

    private final EntityPlayerMP player;
    private final WorldServer source;
    private final WorldServer destination;
    private final PortalSnapshot portal;
    private final PortalMotion arrival;
    private final long started = DEBUG ? System.nanoTime() : 0;
    private long previousStep = started;
    private boolean retiring;
    private boolean retired;
    private boolean mounting;
    private Runnable restoreRelations;
    private PortalMenuTravel window;

    private PortalTeleporter(EntityPlayerMP player, WorldServer destination, PortalSnapshot portal,
        PortalMotion arrival) {
        super(destination);
        this.player = player;
        this.source = player.getServerForPlayer();
        this.destination = destination;
        this.portal = portal;
        this.arrival = arrival;
    }

    public static boolean move(MinecraftServer server, EntityPlayerMP player, WorldServer destination,
        PortalSnapshot portal, PortalMotion arrival) {
        return move(server, player, destination, portal, arrival, null);
    }

    /**
     * Transfers a player to an ender pearl landing across dimensions, preserving the
     * player's look and velocity instead of adopting the projectile's orientation.
     */
    public static boolean pearl(MinecraftServer server, EntityPlayerMP player, WorldServer destination,
        PortalMotion arrival) {
        return move(server, player, destination, null, arrival, null);
    }

    public static boolean move(MinecraftServer server, EntityPlayerMP player, WorldServer destination,
        PortalSnapshot portal, PortalMotion arrival, Runnable restoreRelations) {
        return move(server, player, destination, portal, arrival, restoreRelations, null);
    }

    protected static boolean move(MinecraftServer server, EntityPlayerMP player, WorldServer destination,
        PortalSnapshot portal, PortalMotion arrival, Runnable restoreRelations, PortalMenuTravel window) {
        if (!PortalRelations.present(player) || !PortalTravel.active(player.getServerForPlayer())
            || !PortalTravel.active(destination)) return false;
        int sourceId = player.dimension;
        int targetId = destination.provider.dimensionId;
        if (window != null && !window.current(player)) return false;
        if (window == null && player.openContainer != player.inventoryContainer) {
            player.closeScreen();
            if (player.dimension != sourceId || !PortalRelations.present(player)) return false;
        }
        PortalNetwork.send(
            new TravelMessage(
                sourceId,
                targetId,
                portal,
                arrival,
                window == null ? 0 : window.window(),
                window == null ? 0 : window.widgetSession()),
            player);
        if (player.dimension != sourceId || !PortalRelations.present(player)
            || !PortalTravel.active(player.getServerForPlayer())
            || !PortalTravel.active(destination)) return false;
        if (player.worldObj == destination) {
            Vec3D pos = arrival.position();
            if (portal == null) arrival.apply(player);
            else PortalLiving.transfer(player, player, portal, arrival);
            destination.updateEntityWithOptionalForce(player, false);
            if (player.worldObj != destination || !PortalRelations.present(player)) return false;
            // S21 unloads generated by PlayerManager can remove the player from WorldClient's tick list.
            // When the feet column is ready, acknowledge the new position before retiring the old watcher.
            boolean ready = LiveChunks.prepareLanding(
                player,
                destination,
                MathHelper.floor_double(pos.x()) >> 4,
                MathHelper.floor_double(pos.z()) >> 4);
            if (player.worldObj != destination || !PortalRelations.present(player)) return false;
            if (restoreRelations != null) restoreRelations.run();
            if (ready) player.playerNetServerHandler
                .setPlayerLocation(pos.x(), pos.y(), pos.z(), arrival.yaw(), arrival.pitch());
            var streaming = ImmersivePortals.instance.streaming();
            var group = streaming.previewGroup(player, portal);
            if (group == null || !group.twoWay()) HodgepodgeChunks.updateWatches(player);
            else streaming.relocate(player, group);
            sendArrivalChunks(player, destination, arrival.velocity());
            if (player.worldObj != destination || !PortalRelations.present(player)) return false;
            if (!ready) player.playerNetServerHandler
                .setPlayerLocation(pos.x(), pos.y(), pos.z(), arrival.yaw(), arrival.pitch());
            streaming.arrived(player, portal);
        } else {
            PortalTeleporter teleporter = new PortalTeleporter(player, destination, portal, arrival);
            teleporter.window = window;
            teleporter.restoreRelations = restoreRelations;
            PortalTeleporter previous = transfer;
            transfer = teleporter;
            try {
                server.getConfigurationManager()
                    .transferPlayerToDimension(player, targetId, teleporter);
                teleporter.trace("complete");
            } catch (RuntimeException | LinkageError failure) {
                if (!teleporter.retired && player.worldObj == teleporter.source
                    && player.dimension == sourceId
                    && player.theItemInWorldManager.theWorld == teleporter.source) {
                    ImmersivePortals.LOG
                        .warn("Portal transfer stopped before respawn for {}", player.getUniqueID(), failure);
                    return false;
                }
                // Forge notifies dimension listeners after placement, the position packet and the game-mode handoff.
                // Never replay the event or infer a rollback in the middle of native world bookkeeping.
                if (player.worldObj != destination || player.dimension != targetId
                    || player.theItemInWorldManager.theWorld != destination
                    || !player.isDead && destination.getEntityByID(player.getEntityId()) != player) throw failure;
                ImmersivePortals.LOG
                    .warn("Portal transfer callback failed after arrival of {}", player.getUniqueID(), failure);
            } finally {
                transfer = previous;
                // A different transfer implementation may skip the pre-position hook.
                teleporter.restoreRelations();
            }
            if (player.worldObj != destination || !PortalRelations.present(player)) {
                return false;
            }
            ImmersivePortals.instance.streaming()
                .arrived(player, portal);
            player.sendPlayerAbilities();
            player.playerNetServerHandler.sendPacket(new S09PacketHeldItemChange(player.inventory.currentItem));
            player.playerNetServerHandler.sendPacket(
                new S1FPacketSetExperience(player.experience, player.experienceTotal, player.experienceLevel));
            player.setPlayerHealthUpdated();
            if (portal != null && PortalRelations.present(player) && player.worldObj == destination) {
                try {
                    if (portal.hasFlag(PortalFlags.END_FRAME)) {
                        // Keep the native achievement prerequisites without invoking the credits/respawn branch.
                        if (targetId == 1) player.triggerAchievement(AchievementList.theEnd);
                        else if (sourceId == 1 && targetId == 0) player.triggerAchievement(AchievementList.theEnd2);
                    } else if (portal.hasFlag(PortalFlags.FRAME_BOUND) && targetId == -1) {
                        player.triggerAchievement(AchievementList.portal);
                    }
                } catch (RuntimeException | LinkageError failure) {
                    ImmersivePortals.LOG
                        .warn("Could not award portal travel achievement to {}", player.getUniqueID(), failure);
                }
            }
        }
        if (window != null && player.worldObj == destination && PortalRelations.present(player)) window.arrive(player);
        return player.worldObj == destination && PortalRelations.present(player);
    }

    public static boolean transferringInventory(EntityPlayerMP player) {
        return transfer != null && transfer.player == player
            && transfer.source == player.worldObj
            && transfer.destination.provider.dimensionId == player.dimension
            && PortalConfig.seamlessTravel;
    }

    public static boolean carrying(EntityPlayerMP player) {
        return transferringInventory(player) && transfer.window != null && transfer.window.current(player);
    }

    /**
     * Skips unloading old source chunks after an S07 respawn has already replaced the client world.
     */
    public static boolean discardUnload(EntityPlayerMP player, Chunk chunk) {
        return transfer != null && transfer.retiring
            && transfer.player == player
            && transfer.source == chunk.worldObj
            && PortalConfig.seamlessTravel;
    }

    public static boolean alreadyRemoved(PlayerManager manager, EntityPlayerMP player) {
        return transfer != null && transfer.retired
            && transfer.player == player
            && transfer.source.getPlayerManager() == manager
            && player.worldObj == transfer.destination;
    }

    public static boolean arriving(PlayerManager manager, EntityPlayerMP player) {
        return transfer != null && transfer.player == player
            && transfer.destination == player.worldObj
            && transfer.destination.getPlayerManager() == manager
            && PortalConfig.seamlessTravel;
    }

    public void trace(String stage) {
        if (!DEBUG) return;
        long now = System.nanoTime();
        ImmersivePortals.LOG.info(
            "Portal transfer {} -> {} {} +{}us total={}us tick={}",
            source.provider.dimensionId,
            destination.provider.dimensionId,
            stage,
            (now - previousStep) / 1000,
            (now - started) / 1000,
            player.mcServer.getTickCounter());
        previousStep = now;
    }

    @Override
    public void placeInPortal(Entity entity, double x, double y, double z, float yaw) {
        entity.dimension = destination.provider.dimensionId;
        entity.setWorld(destination);
        if (entity == player && portal != null) PortalLiving.transfer(player, player, portal, arrival);
        else arrival.apply(entity);
    }

    /**
     * Places the player at the computed portal exit, overriding vanilla's special-case
     * spawn placement when entering or leaving the End.
     */
    public void placePlayer(EntityPlayerMP player) {
        trace("respawn");
        // Forge's UnWatch event has no world. Listeners such as CodeChickenLib look up the old coordinates
        // through player.worldObj, so retire the source watches while it still identifies the source.
        if (player.worldObj == source) {
            int targetId = player.dimension;
            retiring = true;
            try {
                player.dimension = source.provider.dimensionId;
                ImmersivePortals.instance.streaming()
                    .leaveWorld(player);
                source.getPlayerManager()
                    .removePlayer(player);
                retired = true;
            } finally {
                player.dimension = targetId;
                retiring = false;
            }
        }
        trace("unwatch");
        placeInPortal(player, player.posX, player.posY, player.posZ, player.rotationYaw);
        destination.spawnEntityInWorld(player);
        trace("placement");
    }

    /**
     * Deliver the first ready batch before the position acknowledgement. Only take chunks already queued for
     * this player and perform the same tile, entity and Forge watch notifications as EntityPlayerMP.onUpdate.
     */
    public void sendArrivalChunks(EntityPlayerMP player) {
        HodgepodgeChunks.prepareSnapshot(player, destination);
        sendArrivalChunks(player, destination, arrival.velocity());
        // The player can now resolve the mount's spawn packet. Attach before the S08 that resumes movement.
        mounting = true;
        try {
            restoreRelations();
        } finally {
            mounting = false;
        }
        if (PortalConfig.seamlessTravel && player == this.player
            && player.worldObj == destination
            && PortalRelations.present(player)) sendMovement(player);
    }

    /**
     * S08 can precede normal speed updates by one tick after S07 restores default speeds.
     */
    private static void sendMovement(EntityPlayerMP player) {
        var abilities = player.capabilities;
        if (abilities.isFlying || abilities.allowFlying != abilities.isCreativeMode
            || abilities.getFlySpeed() != 0.05F
            || abilities.getWalkSpeed() != 0.1F)
            player.playerNetServerHandler.sendPacket(new S39PacketPlayerAbilities(abilities));
        var speed = player.getEntityAttribute(SharedMonsterAttributes.movementSpeed);
        if (speed != null && speed.getAttribute()
            .getShouldWatch()
            && (speed.getBaseValue() != 0.1F || !speed.func_111122_c()
                .isEmpty()))
            player.playerNetServerHandler
                .sendPacket(new S20PacketEntityProperties(player.getEntityId(), List.of(speed)));
    }

    private void restoreRelations() {
        if (restoreRelations == null || player.worldObj != destination) return;
        var action = restoreRelations;
        restoreRelations = null;
        action.run();
    }

    public static boolean positioningMount(EntityPlayerMP rider, double x, double y, double z, float yaw, float pitch) {
        if (transfer == null || !transfer.mounting || transfer.player != rider || rider.ridingEntity == null)
            return false;
        var arrival = transfer.arrival;
        var pos = arrival.position();
        return x == pos.x() && y == pos.y() && z == pos.z() && yaw == arrival.yaw() && pitch == arrival.pitch();
    }

    private static void sendArrivalChunks(EntityPlayerMP player, WorldServer destination, Vec3D velocity) {
        if (!PortalConfig.seamlessTravel || player.worldObj != destination || player.loadedChunks.isEmpty()) return;
        new LandingBatch(player, destination).send(velocity);
    }

    private static class LandingBatch {

        private final EntityPlayerMP player;
        private final WorldServer world;
        private final int cx;
        private final int cz;
        private final int limit = Math.min(25, S26PacketMapChunkBulk.func_149258_c());
        private final List<Chunk> chunks = new ArrayList<>(limit);
        private int checked;

        private LandingBatch(EntityPlayerMP player, WorldServer world) {
            this.player = player;
            this.world = world;
            cx = MathHelper.floor_double(player.posX) >> 4;
            cz = MathHelper.floor_double(player.posZ) >> 4;
        }

        private void take(int x, int z) {
            int dx = x - cx, dz = z - cz;
            if (chunks.size() >= limit || dx < -2 || dx > 2 || dz < -2 || dz > 2) return;
            int bit = 1 << ((dx + 2) * 5 + dz + 2);
            if ((checked & bit) != 0) return;
            checked |= bit;
            var chunk = Cell.loadedColumn(world, x, z);
            if (chunk != null && chunk.func_150802_k() && player.loadedChunks.remove(chunk.getChunkCoordIntPair()))
                chunks.add(chunk);
        }

        private void member(Entity entity) {
            if (chunks.size() < Math.max(1, limit - 2)) take(entity.chunkCoordX, entity.chunkCoordZ);
        }

        private void footprint(double dx, double dz, double margin) {
            var box = player.boundingBox;
            int left = Math.max(cx - 2, MathHelper.floor_double(box.minX + dx - margin) >> 4);
            int right = Math.min(cx + 2, MathHelper.floor_double(Math.nextDown(box.maxX + dx + margin)) >> 4);
            int back = Math.max(cz - 2, MathHelper.floor_double(box.minZ + dz - margin) >> 4);
            int front = Math.min(cz + 2, MathHelper.floor_double(Math.nextDown(box.maxZ + dz + margin)) >> 4);
            for (int x = left; x <= right; x++) for (int z = back; z <= front; z++) take(x, z);
        }

        /**
         * Include the mount and diagonal steps in the first native chunk batch before acknowledging movement.
         */
        private void send(Vec3D velocity) {
            take(cx, cz);
            PortalRelations.arrivalMembers(player, this::member);
            footprint(0, 0, 0);
            take(
                MathHelper.floor_double(player.posX + velocity.x()) >> 4,
                MathHelper.floor_double(player.posZ + velocity.z()) >> 4);
            footprint(velocity.x(), velocity.z(), 0);
            var server = player.mcServer;
            boolean local = PortalConfig.smoothArrivalGeneration && velocity.lengthSquared() <= 1
                && !server.isDedicatedServer()
                && server.isSinglePlayer()
                && server.getCurrentPlayerCount() == 1;
            boolean prepared = chunks.size() < limit && hasLanding();
            boolean ready = prepared && prepareLanding(velocity, local);
            /*
             * Sending farther columns cannot repair a missing landing neighbor.
             */
            if (!ready && !(local && prepared)) fillBatch();
            LiveChunks.send(player, world, chunks, arriving(world.getPlayerManager(), player));
            if (local && ready && player.worldObj == world && player instanceof Delivery receiver) {
                receiver.ipclassic$paceColumns(server.getTickCounter(), player.dimension, cx, cz);
            }
        }

        /*
         * The first native column supersedes every preview section at the feet, including freshly changed rails.
         */
        private boolean hasLanding() {
            if (!PortalConfig.prepareDimensions || !arriving(world.getPlayerManager(), player) || chunks.isEmpty())
                return false;
            var center = chunks.get(0);
            return center.xPosition == cx && center.zPosition == cz;
        }

        private boolean prepareLanding(Vec3D velocity, boolean local) {
            footprint(0, 0, 1);
            footprint(velocity.x() * 2, velocity.z() * 2, 1);
            if (chunks.size() >= limit) return false;
            var group = ImmersivePortals.instance.streaming()
                .previewGroup(player, transfer.portal);
            boolean preview = group != null && (local || group.twoWay());
            int section = MathHelper.floor_double(player.posY) >> 4;
            int ahead = MathHelper.floor_double(player.posY + velocity.y() * 2) >> 4;
            boolean ready = cover(cx - 1, cz, section, ahead, preview);
            ready &= cover(cx + 1, cz, section, ahead, preview);
            ready &= cover(cx, cz - 1, section, ahead, preview);
            ready &= cover(cx, cz + 1, section, ahead, preview);
            return ready;
        }

        private boolean cover(int x, int z, int section, int ahead, boolean preview) {
            if (preview) {
                var streaming = ImmersivePortals.instance.streaming();
                var pos = new ColumnPos(world.provider.dimensionId, x, z);
                if (streaming.prepared(player, pos, section)
                    && (section == ahead || streaming.prepared(player, pos, ahead))) return true;
            }
            take(x, z);
            for (var chunk : chunks) if (chunk.xPosition == x && chunk.zPosition == z) return true;
            return false;
        }

        private void fillBatch() {
            for (int ring = 1; ring <= 4 && chunks.size() < limit; ring++) {
                for (int dx = -2; dx <= 2 && chunks.size() < limit; dx++) {
                    int dz = ring - Math.abs(dx);
                    if (dz < 0 || dz > 2) continue;
                    take(cx + dx, cz - dz);
                    if (dz > 0) take(cx + dx, cz + dz);
                }
            }
        }
    }
}
