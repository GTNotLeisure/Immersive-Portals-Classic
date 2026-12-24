// Adapted for Minecraft 1.7.10 from Immersive Portals Reforged. See META-INF/NOTICE.
package dev.immersiveportals.classic.core.portal;

public class PortalFlags {

    private PortalFlags() {}

    public static final int VISIBLE = 1;
    public static final int TELEPORTABLE = 1 << 1;
    public static final int INTERACTABLE = 1 << 2;
    public static final int MIRROR = 1 << 3;
    public static final int CROSS_COLLISION = 1 << 4;
    public static final int SHOW_SELF = 1 << 5;
    public static final int FUSE_VIEW = 1 << 6;
    public static final int MERGEABLE = 1 << 7;
    public static final int SCALES_ENTITIES = 1 << 8;
    public static final int ROTATES_GRAVITY = 1 << 9;
    public static final int OCCLUSION_CULLABLE = 1 << 10;
    public static final int PLAYER_SPECIFIC = 1 << 11;
    public static final int FRAME_BOUND = 1 << 12;
    public static final int EDGE_FLOW = 1 << 15;
    public static final int FLIP_BACKFACE = 1 << 16;
    public static final int CLOSING = 1 << 17;
    public static final int END_FRAME = 1 << 18;
    public static final int FLOATING_ENTRY = 1 << 19;
    public static final int FLOATING_EXIT = 1 << 20;

    public static final int DEFAULTS = VISIBLE | TELEPORTABLE
        | INTERACTABLE
        | CROSS_COLLISION
        | MERGEABLE
        | SCALES_ENTITIES
        | OCCLUSION_CULLABLE;

    public static boolean has(int flags, int flag) {
        return (flags & flag) == flag;
    }

    public static int with(int flags, int flag, boolean on) {
        return on ? flags | flag : flags & ~flag;
    }
}
