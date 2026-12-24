package dev.immersiveportals.classic.server;

import java.util.List;

import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.world.ChunkCoordIntPair;

import dev.immersiveportals.classic.ImmersivePortals;

public class ChunkUpdateTrace {

    public static final boolean ENABLED = Boolean.getBoolean("ipclassic.debugTransfer");
    private static int packets;
    private static int unwatched;
    private static int pending;
    private static int recipients;
    private static int skipped;

    private ChunkUpdateTrace() {}

    public static void skipPending() {
        if (ENABLED) skipped++;
    }

    public static void record(List<EntityPlayerMP> watchers, ChunkCoordIntPair column) {
        packets++;
        if (watchers.isEmpty()) {
            unwatched++;
            return;
        }
        int ready = 0;
        for (var player : watchers) {
            if (!player.loadedChunks.contains(column)) ready++;
        }
        if (ready == 0) pending++;
        recipients += ready;
    }

    public static void flush(int tick) {
        if (!ENABLED || packets == 0 && skipped == 0) return;
        ImmersivePortals.LOG.info(
            "Portal S21 tick={} built={} unwatched={} pendingOnly={} withRecipients={} recipients={} pendingSkipped={}",
            tick,
            packets,
            unwatched,
            pending,
            packets - unwatched - pending,
            recipients,
            skipped);
        packets = unwatched = pending = recipients = skipped = 0;
    }
}
