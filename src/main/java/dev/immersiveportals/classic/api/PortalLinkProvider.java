package dev.immersiveportals.classic.api;

import net.minecraft.tileentity.TileEntity;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.util.ForgeDirection;

@FunctionalInterface
public interface PortalLinkProvider {

    public record Endpoint(WorldServer world, TileEntity tile, ForgeDirection side) {}

    /**
     * Return null if either endpoint is unsupported or the connection is not authorized.
     */
    Binding connect(Endpoint source, Endpoint target);

    /*
     * Both endpoints must opt in before a fully covered structure cut can replace ordinary adjacency.
     */
    default boolean structureEndpoint(Endpoint endpoint) {
        return false;
    }

    public interface Binding {

        boolean valid();

        /**
         * Check the reciprocal route and current permissions again for every call.
         */
        default boolean valid(PortalConnections.Link route) {
            return valid();
        }

        void disconnect();
    }
}
