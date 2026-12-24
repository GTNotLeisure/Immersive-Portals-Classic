// Adapted for Minecraft 1.7.10 from Immersive Portals Reforged. See META-INF/NOTICE.
package dev.immersiveportals.classic.core.frame;

@FunctionalInterface
public interface BlockLookup {

    BlockKind classify(int x, int y, int z);
}
