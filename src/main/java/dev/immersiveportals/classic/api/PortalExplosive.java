package dev.immersiveportals.classic.api;

import java.util.Objects;

import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityLivingBase;

import dev.immersiveportals.classic.travel.PortalProjectiles;

public interface PortalExplosive<T extends Entity> {

    /**
     * Returns false for a duplicate registration or vanilla TNT, which has a built-in handler.
     */
    public static <T extends Entity> boolean register(Class<T> type, PortalExplosive<? super T> provider) {
        return PortalProjectiles.register(Objects.requireNonNull(type), Objects.requireNonNull(provider));
    }

    /**
     * Restore extra state after ordinary NBT deserialization. Return false to leave the source in place.
     */
    public boolean copy(T source, T target);

    /**
     * Pure comparison before and after Forge's join callbacks. The igniter is checked separately.
     */
    public boolean matches(T source, T target);

    /**
     * May return null for an unowned explosive.
     */
    public EntityLivingBase igniter(T entity);

    /**
     * Also called when the original igniter crosses later or its world unloads.
     */
    public void setIgniter(T entity, EntityLivingBase igniter);
}
