// Adapted for Minecraft 1.7.10 from Immersive Portals Reforged. See META-INF/NOTICE.
package dev.immersiveportals.classic.core.portal;

public enum GroupRole {

    PRIMARY,
    BACKFACE,
    REVERSE,
    REVERSE_BACKFACE;

    public GroupRole paired() {
        return switch (this) {
            case PRIMARY -> REVERSE;
            case REVERSE -> PRIMARY;
            case BACKFACE -> REVERSE_BACKFACE;
            case REVERSE_BACKFACE -> BACKFACE;
        };
    }
}
