package dev.immersiveportals.classic.compat;

import net.minecraftforge.common.util.ForgeDirection;

import dev.immersiveportals.classic.server.PortalInteraction.Target;
import gregtech.api.covers.CoverRegistry;
import gregtech.api.metatileentity.BaseMetaTileEntity;
import gregtech.common.covers.Cover;

public class GtMenuCovers {

    private static final GtMenuCovers INVALID = new GtMenuCovers(new Cover[0], 0);
    private final Cover[] sides;
    private final long expected;
    private boolean template;

    private GtMenuCovers(Cover[] sides, long expected) {
        this.sides = sides;
        this.expected = expected;
    }

    /*
     * Only an empty, non-sneaking hand uses the actual hit face for a GT machine.
     */
    public static GtMenuCovers capture(Target target) {
        if (!(target.tile() instanceof BaseMetaTileEntity host)) return null;
        var hit = ForgeDirection.getOrientation(target.hit().sideHit);
        if (hit == ForgeDirection.UNKNOWN || host.getCoverAtSide(hit) != CoverRegistry.NO_COVER) return INVALID;
        Cover[] sides = null;
        for (var side : ForgeDirection.VALID_DIRECTIONS) {
            var cover = host.getCoverAtSide(side);
            if (cover == CoverRegistry.NO_COVER) continue;
            if (cover == null || !cover.isValid() || cover.getTile() != host || cover.getSide() != side) return INVALID;
            if (sides == null) sides = new Cover[ForgeDirection.VALID_DIRECTIONS.length];
            sides[side.ordinal()] = cover;
        }
        return sides == null ? null : new GtMenuCovers(sides, 0);
    }

    public static GtMenuCovers client(long expected) {
        return new GtMenuCovers(null, expected);
    }

    public boolean current(BaseMetaTileEntity host) {
        if (this == INVALID || host.getWorldObj() == null) return false;
        if (sides == null) return host.getWorldObj().isRemote;
        if (host.getWorldObj().isRemote) return false;
        for (var side : ForgeDirection.VALID_DIRECTIONS) {
            var cover = sides[side.ordinal()];
            var actual = host.getCoverAtSide(side);
            if (cover == null) {
                if (actual != CoverRegistry.NO_COVER) return false;
            } else if (actual != cover || !cover.isValid() || cover.getTile() != host || cover.getSide() != side)
                return false;
        }
        return true;
    }

    public void suppressTabs() {
        template = true;
    }

    public boolean standard() {
        return template;
    }

    public boolean accepts(long layout) {
        return template && sides == null && layout == expected;
    }
}
