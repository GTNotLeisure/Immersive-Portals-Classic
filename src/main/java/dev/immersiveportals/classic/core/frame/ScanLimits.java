// Adapted for Minecraft 1.7.10 from Immersive Portals Reforged. See META-INF/NOTICE.
package dev.immersiveportals.classic.core.frame;

public record ScanLimits(int minWidth, int minHeight, int maxWidth, int maxHeight, int maxCells,
    boolean requireRectangle, boolean requireCorners) {

    public static final ScanLimits NETHER_LIKE = new ScanLimits(1, 1, 21, 21, 21 * 21, false, false);

    public ScanLimits {
        if (minWidth < 1 || minHeight < 1 || maxWidth < minWidth || maxHeight < minHeight || maxCells < 1) {
            throw new IllegalArgumentException("invalid scan limits");
        }
    }
}
