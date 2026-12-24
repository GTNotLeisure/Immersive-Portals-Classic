package dev.immersiveportals.classic.api;

import net.minecraft.entity.Entity;

public interface PortalProjectile {

    /**
     * Restore extra in-flight state from the source after the destination has loaded independent NBT.
     */
    public boolean ipclassic$restoreFlight(Entity source);

    /**
     * Verify the restored payload before and after the cancellable destination join.
     */
    public boolean ipclassic$matchesFlight(Entity source);

    /**
     * Match the projectile's own collision policy, including inactive shots and client-only predictions.
     */
    public boolean ipclassic$hitsEntities(boolean client);

    public interface Thrown extends PortalProjectile {

        public boolean ipclassic$isEmbedded();

        public int ipclassic$getFlightTime();

        public Entity ipclassic$getShooter();

        public void ipclassic$setShooter(Entity shooter);

        public default boolean ipclassic$ignoresShooter() {
            return ipclassic$getFlightTime() < 5;
        }
    }
}
