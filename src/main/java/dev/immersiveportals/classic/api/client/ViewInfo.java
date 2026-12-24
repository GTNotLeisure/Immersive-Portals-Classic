// Adapted for Minecraft 1.7.10 from Immersive Portals Reforged. See META-INF/NOTICE.
package dev.immersiveportals.classic.api.client;

import dev.immersiveportals.classic.core.math.Vec3D;
import dev.immersiveportals.classic.core.portal.PortalSnapshot;

public record ViewInfo(int depth, PortalSnapshot portal, String dimension, Vec3D eye, boolean reduced) {}
