package dev.immersiveportals.classic.api;

import dev.immersiveportals.classic.core.plan.TimingWindow;
import dev.immersiveportals.classic.core.plan.TimingWindow.Summary;

public record PortalStats(long crossings, long denied, int watchedChunks, int viewers, long bytesSent, int waitingDoors,
    int exitSearches, int projectiles, int pendingLoads, int retiringChunks) {

    public PortalStats(long crossings, long denied, int watchedChunks, int viewers, long bytesSent, int waitingDoors,
        int exitSearches, int projectiles) {
        this(crossings, denied, watchedChunks, viewers, bytesSent, waitingDoors, exitSearches, projectiles, 0, 0);
    }

    public PortalStats(long crossings, long denied, int watchedChunks, int viewers, long bytesSent) {
        this(crossings, denied, watchedChunks, viewers, bytesSent, 0, 0, 0);
    }

    public static final PortalStats EMPTY = new PortalStats(0, 0, 0, 0, 0);
    private static final TimingWindow PLAYER_TRAVEL = new TimingWindow();
    private static final TimingWindow ENTITY_TRAVEL = new TimingWindow();
    private static final TimingWindow STREAMING = new TimingWindow();
    private static long successes;
    private static long refusals;
    private static int chunks;
    private static int activeViewers;
    private static long bytes;
    private static int pending;
    private static int searches;
    private static int flights;
    private static int reads;
    private static int retiring;

    public static PortalStats stats() {
        return new PortalStats(
            successes,
            refusals,
            chunks,
            activeViewers,
            bytes,
            pending,
            searches,
            flights,
            reads,
            retiring);
    }

    public static void tools(int waitingDoors, int exitSearches, int projectiles) {
        pending = waitingDoors;
        searches = exitSearches;
        flights = projectiles;
    }

    public static boolean toolsActive() {
        return pending > 0 || searches > 0 || flights > 0;
    }

    public static void crossing(boolean success) {
        if (success) successes++;
        else refusals++;
    }

    public static void dimensionTransfer(boolean player, long nanos) {
        (player ? PLAYER_TRAVEL : ENTITY_TRAVEL).add(nanos);
    }

    public static void streamed(long nanos) {
        if (nanos > 0) STREAMING.add(nanos);
    }

    public static Summary playerTravel() {
        return PLAYER_TRAVEL.summary();
    }

    public static Summary entityTravel() {
        return ENTITY_TRAVEL.summary();
    }

    public static Summary streaming() {
        return STREAMING.summary();
    }

    public static void watching(int watched, int players) {
        watching(watched, players, 0, 0);
    }

    /** Return true when the final pending ticket has been released so the idle display can be refreshed. */
    public static boolean watching(int watched, int players, int loading, int draining) {
        boolean idle = chunks + retiring > 0 && watched + draining == 0;
        chunks = watched;
        activeViewers = players;
        reads = loading;
        retiring = draining;
        return idle;
    }

    public static void sent(int size) {
        bytes += size;
    }

    public static void reset() {
        PLAYER_TRAVEL.clear();
        ENTITY_TRAVEL.clear();
        STREAMING.clear();
        successes = refusals = bytes = 0;
        chunks = activeViewers = reads = retiring = 0;
        tools(0, 0, 0);
    }
}
