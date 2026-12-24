package dev.immersiveportals.classic.compat;

import java.util.function.Supplier;

import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.util.MovingObjectPosition;

import cpw.mods.fml.common.Optional;
import crazypants.enderio.conduit.geom.CollidableComponent;

public class EnderConduits {

    private static final ThreadLocal<EntityPlayer> VIEWER = new ThreadLocal<>();

    private EnderConduits() {}

    public static EntityPlayer viewer() {
        return VIEWER.get();
    }

    /*
     * Ender IO needs the viewer to filter facades and hidden conduits during block collision callbacks.
     */
    public static MovingObjectPosition trace(EntityPlayer player, Supplier<MovingObjectPosition> trace) {
        var previous = VIEWER.get();
        VIEWER.set(player);
        try {
            return trace.get();
        } finally {
            if (previous == null) VIEWER.remove();
            else VIEWER.set(previous);
        }
    }

    @Optional.Method(modid = Mods.Id.ENDER_IO)
    public static int part(MovingObjectPosition hit) {
        if (!(hit.hitInfo instanceof CollidableComponent part)) return hit.subHit;
        int type = part.conduitType == null ? 0
            : part.conduitType.getName()
                .hashCode();
        int direction = part.dir == null ? -1 : part.dir.ordinal();
        int connector = part.data instanceof Enum<?>value ? value.ordinal() : -1;
        return ((31 * type + part.bound.hashCode()) * 31 + direction) * 31 + connector;
    }
}
