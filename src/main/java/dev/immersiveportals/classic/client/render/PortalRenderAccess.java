package dev.immersiveportals.classic.client.render;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.WorldClient;
import net.minecraft.world.IBlockAccess;
import net.minecraft.world.World;

import dev.immersiveportals.classic.client.RemoteBlocks;

public class PortalRenderAccess implements AutoCloseable {

    private static PortalRenderAccess active;
    private final PortalRenderAccess previous;
    private final Thread owner;
    private final WorldClient client;
    private final RemoteBlocks snapshot;

    private PortalRenderAccess(WorldClient client, RemoteBlocks snapshot) {
        this.previous = active;
        this.owner = Thread.currentThread();
        this.client = client;
        this.snapshot = snapshot;
        active = this;
    }

    public static PortalRenderAccess enter(IBlockAccess blocks) {
        return enter(blocks, false);
    }

    protected static PortalRenderAccess enter(IBlockAccess blocks, boolean borrowedDispatcher) {
        var current = active;
        if (borrowedDispatcher && blocks instanceof WorldClient world) return new PortalRenderAccess(world, null);
        if (blocks instanceof RemoteBlocks remote) {
            var client = Minecraft.getMinecraft();
            if (client == null || client.theWorld == null || !client.func_152345_ab()) return null;
            return new PortalRenderAccess(client.theWorld, remote);
        }
        /*
         * A local draw nested inside a remote callback must temporarily hide the enclosing view.
         */
        return current != null && current.owner == Thread.currentThread() && current.snapshot != null
            ? new PortalRenderAccess(current.client, null)
            : null;
    }

    /*
     * A dispatcher temporarily bound to another world must leave the native, position-only cache untouched.
     */
    public static boolean cacheTileLight(World world) {
        var scope = active;
        return !(world instanceof RemoteBlocks)
            && (scope == null || scope.client != world || scope.owner != Thread.currentThread());
    }

    public static RemoteBlocks snapshot(Object world) {
        var scope = active;
        if (scope == null || scope.client != world || scope.owner != Thread.currentThread() || scope.snapshot == null)
            return null;
        var client = Minecraft.getMinecraft();
        return client != null && client.theWorld == world ? scope.snapshot : null;
    }

    @Override
    public void close() {
        if (active == this && owner == Thread.currentThread()) active = previous;
    }
}
