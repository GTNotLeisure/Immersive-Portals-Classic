// Adapted for Minecraft 1.7.10 from Immersive Portals Reforged. See META-INF/NOTICE.
package dev.immersiveportals.classic.core.plan;

import java.util.Collection;

import dev.immersiveportals.classic.core.math.Box3D;
import dev.immersiveportals.classic.core.portal.PortalSnapshot;

@FunctionalInterface
public interface PortalSource {

    Collection<PortalSnapshot> portalsIn(String dimension, Box3D area);
}
