package dev.immersiveportals.classic.mixins.early;

import java.util.List;

import net.minecraft.entity.Entity;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.util.MathHelper;
import net.minecraft.world.chunk.Chunk;

import org.spongepowered.asm.mixin.Dynamic;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;

import dev.immersiveportals.classic.ImmersivePortals;
import dev.immersiveportals.classic.config.PortalConfig;
import dev.immersiveportals.classic.travel.PortalTeleporter;
import dev.immersiveportals.classic.travel.PortalTravel;
import dev.immersiveportals.classic.travel.PortalTravel.PlayerMoves;

@Mixin(EntityPlayerMP.class)
public abstract class MixinPortalDelivery implements PortalTeleporter.Delivery {

    @Unique
    private static final String IPCLASSIC_BULK_LIMIT = "Lnet/minecraft/network/play/server/S26PacketMapChunkBulk;func_149258_c()I";

    @Unique
    private static final String IPCLASSIC_BULK_PACKET = "Lnet/minecraft/network/play/server/S26PacketMapChunkBulk;<init>(Ljava/util/List;)V";

    @Unique
    private static final int IPCLASSIC_ACK_LIMIT = 4;

    @Unique
    private static final int IPCLASSIC_CHAIN_TICKS = 6;

    @Unique
    private boolean ipclassic$pacing;
    @Unique
    private int ipclassic$arrivalTick;
    @Unique
    private int ipclassic$delayedTicks;
    @Unique
    private int ipclassic$destination;
    @Unique
    private int ipclassic$chunkX;
    @Unique
    private int ipclassic$chunkZ;
    @Unique
    private int ipclassic$nextDepartureCheck;
    @Unique
    private int ipclassic$chainTick;
    @Unique
    private int ipclassic$chainLimit;
    @Unique
    private int ipclassic$riderTick = Integer.MIN_VALUE;
    @Unique
    private int ipclassic$riderDimension;
    @Unique
    private int ipclassic$riderRemaining = -1;
    @Unique
    private int ipclassic$riderBatch;

    @Override
    public void ipclassic$paceColumns(int tick, int dimension, int chunkX, int chunkZ) {
        ipclassic$pacing = true;
        ipclassic$arrivalTick = tick;
        ipclassic$delayedTicks = 0;
        ipclassic$destination = dimension;
        ipclassic$chunkX = chunkX;
        ipclassic$chunkZ = chunkZ;
        ipclassic$chainTick = tick - 1;
        ipclassic$riderTick = tick - 1;
        ipclassic$riderRemaining = -1;
    }

    @ModifyExpressionValue(method = "onUpdate", at = @At(value = "INVOKE", target = IPCLASSIC_BULK_LIMIT), require = 0)
    private int ipclassic$nativeLimit(int nativeLimit) {
        return ipclassic$deliveryLimit(nativeLimit);
    }

    @Dynamic("Player API moves the native chunk loop to localOnUpdate")
    @ModifyExpressionValue(
        method = "localOnUpdate",
        remap = false,
        at = @At(value = "INVOKE", remap = true, target = IPCLASSIC_BULK_LIMIT),
        require = 0)
    private int ipclassic$localLimit(int nativeLimit) {
        return ipclassic$deliveryLimit(nativeLimit);
    }

    @ModifyArg(method = "onUpdate", at = @At(value = "INVOKE", target = IPCLASSIC_BULK_PACKET), index = 0, require = 0)
    private List<Chunk> ipclassic$nativeBatch(List<Chunk> selected) {
        return ipclassic$countBatch(selected);
    }

    @Dynamic("Player API moves the native chunk loop to localOnUpdate")
    @ModifyArg(
        method = "localOnUpdate",
        remap = false,
        at = @At(value = "INVOKE", remap = true, target = IPCLASSIC_BULK_PACKET),
        index = 0,
        require = 0)
    private List<Chunk> ipclassic$localBatch(List<Chunk> selected) {
        return ipclassic$countBatch(selected);
    }

    /*
     * Charge distant columns once, after selection and before the native packet constructor.
     */
    @Unique
    private List<Chunk> ipclassic$countBatch(List<Chunk> selected) {
        if (ipclassic$riderRemaining < 0) return selected;
        var player = (EntityPlayerMP) (Object) this;
        var mount = player.ridingEntity;
        if (mount == null || player.dimension != ipclassic$riderDimension
            || player.mcServer == null
            || player.mcServer.getTickCounter() != ipclassic$riderTick) return selected;
        ipclassic$riderBatch = 0;
        for (var chunk : selected) {
            if (ipclassic$riderRemaining == 0) break;
            if (chunk.worldObj == player.worldObj && !ipclassic$near(player, chunk.xPosition, chunk.zPosition)
                && !ipclassic$near(mount, chunk.xPosition, chunk.zPosition)) ipclassic$riderRemaining--;
        }
        return selected;
    }

    @Unique
    private static boolean ipclassic$near(Entity entity, int x, int z) {
        return Math.abs(x - (MathHelper.floor_double(entity.posX) >> 4)) <= 2
            && Math.abs(z - (MathHelper.floor_double(entity.posZ) >> 4)) <= 2;
    }

    @Unique
    private static boolean ipclassic$urgent(EntityPlayerMP player) {
        var mount = player.ridingEntity;
        for (var column : player.loadedChunks) {
            if (column == null || ipclassic$near(player, column.chunkXPos, column.chunkZPos)
                || mount != null && ipclassic$near(mount, column.chunkXPos, column.chunkZPos)) return true;
        }
        return false;
    }

    @Unique
    private int ipclassic$riderLimit(EntityPlayerMP player, int tick, int limit, boolean arriving) {
        var mount = player.ridingEntity;
        if (limit <= 0 || mount == null
            || mount.isDead
            || mount.worldObj != player.worldObj
            || mount.riddenByEntity != player
            || !PortalConfig.entityTravel) return limit;
        if (tick != ipclassic$riderTick || player.dimension != ipclassic$riderDimension) {
            ipclassic$riderTick = tick;
            ipclassic$riderDimension = player.dimension;
            ipclassic$riderBatch = 0;
            ipclassic$riderRemaining = ImmersivePortals.proxy != null
                && ImmersivePortals.proxy.isLocalSinglePlayer(player)
                && (arriving || PortalTravel.ridingNearOpening(player)) ? limit : -1;
        }
        if (ipclassic$riderRemaining < 0 || ipclassic$riderRemaining >= limit) return limit;
        if (ipclassic$riderBatch == 0)
            ipclassic$riderBatch = ipclassic$urgent(player) ? limit : ipclassic$riderRemaining;
        return Math.min(limit, ipclassic$riderBatch);
    }

    @Unique
    private int ipclassic$deliveryLimit(int nativeLimit) {
        var player = (EntityPlayerMP) (Object) this;
        if (!ipclassic$pacing) return ipclassic$departureLimit(player, nativeLimit);
        int tick = player.mcServer.getTickCounter();
        int elapsed = tick - ipclassic$arrivalTick;
        if (elapsed < 0 || player.dimension != ipclassic$destination
            || MathHelper.floor_double(player.posX) >> 4 != ipclassic$chunkX
            || MathHelper.floor_double(player.posZ) >> 4 != ipclassic$chunkZ
            || !PortalConfig.seamlessTravel
            || !PortalConfig.prepareDimensions
            || !PortalConfig.smoothArrivalGeneration
            || player.mcServer.getCurrentPlayerCount() != 1) {
            ipclassic$pacing = false;
            return nativeLimit;
        }
        /*
         * Count ticks once even though the native loop checks this limit for every column.
         */
        if (elapsed > 1 && elapsed <= IPCLASSIC_ACK_LIMIT
            && player.playerNetServerHandler instanceof PlayerMoves moves
            && moves.ipclassic$awaitingPortal()) ipclassic$delayedTicks = elapsed - 1;
        int step = elapsed - ipclassic$delayedTicks;
        if (step <= 3 || elapsed <= IPCLASSIC_CHAIN_TICKS) {
            int limit = step <= 3 ? Math.min(nativeLimit, Math.max(1, step)) : nativeLimit;
            if (step <= 1 || player.ridingEntity != null) return ipclassic$riderLimit(player, tick, limit, step <= 3);
            return ipclassic$departureLimit(player, limit);
        }
        ipclassic$pacing = false;
        if (ipclassic$delayedTicks > 0 && Boolean.getBoolean("ipclassic.debugTransfer")) ImmersivePortals.LOG.info(
            "Portal S26 dimension={} delayedTicks={} elapsed={} nativeLimit={}",
            ipclassic$destination,
            ipclassic$delayedTicks,
            elapsed,
            nativeLimit);
        return ipclassic$departureLimit(player, nativeLimit);
    }

    /*
     * Test the native queue once and leave it intact for the next tick if the player does not cross.
     */
    @Unique
    private int ipclassic$departureLimit(EntityPlayerMP player, int nativeLimit) {
        if (nativeLimit <= 0 || !PortalConfig.seamlessTravel
            || !PortalConfig.prepareDimensions
            || !PortalConfig.smoothArrivalGeneration
            || player.mcServer == null) return nativeLimit;
        int tick = player.mcServer.getTickCounter();
        if (player.ridingEntity != null) return ipclassic$riderLimit(player, tick, nativeLimit, false);
        if (ipclassic$pacing && tick == ipclassic$chainTick) return Math.min(nativeLimit, ipclassic$chainLimit);
        if (tick - ipclassic$nextDepartureCheck < 0) return nativeLimit;
        ipclassic$nextDepartureCheck = tick + 1;
        if (ImmersivePortals.proxy == null || !ImmersivePortals.proxy.isLocalSinglePlayer(player)) return nativeLimit;
        var face = PortalTravel.departureAhead(player, tick);
        if (face == null) return nativeLimit;
        boolean urgent = ipclassic$urgent(player);
        if (urgent && !ipclassic$pacing) return nativeLimit;
        /*
         * The landing batch is already on the wire. Keep one slot for nearby terrain across repeated loop checks.
         */
        int limit = urgent ? 1 : 0;
        if (ipclassic$pacing) {
            ipclassic$chainTick = tick;
            ipclassic$chainLimit = limit;
        }
        ipclassic$nextDepartureCheck = tick + 2;
        if (Boolean.getBoolean("ipclassic.debugTransfer")) ImmersivePortals.LOG.info(
            "Portal S26 departure tick={} dimension={} target={} queued={} nativeLimit={} limit={}",
            tick,
            player.dimension,
            face.portal()
                .targetDimension(),
            player.loadedChunks.size(),
            nativeLimit,
            limit);
        return limit;
    }
}
