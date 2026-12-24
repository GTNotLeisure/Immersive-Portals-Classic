package dev.immersiveportals.classic.frameless;

import dev.immersiveportals.classic.core.frame.PlacementSearch;

public class DoorCandidates {

    public static final int SHOT_RADIUS = 8;

    private final DoorSite origin;
    private final int radius;
    private final int vertical;
    private int ring;
    private int index;
    private int level;
    private DoorSite column;

    public DoorCandidates(DoorSite origin, int radius, int vertical) {
        this.origin = origin;
        this.radius = radius;
        this.vertical = vertical;
        column = origin;
    }

    public static DoorCandidates forShot(DoorSite origin) {
        return origin.floating() ? new DoorCandidates(origin, 0, 0)
            : new DoorCandidates(origin, SHOT_RADIUS, shotVertical(origin));
    }

    public static int shotVertical(DoorSite origin) {
        return origin.horizontal() ? 2 : 3;
    }

    public boolean columnStart() {
        return level == 0;
    }

    public DoorSite current() {
        if (column == null || level == 0) return column;
        int offset = ((level + 1) / 2) * ((level & 1) == 1 ? 1 : -1);
        return column.offset(0, offset, 0);
    }

    public void advance() {
        if (column == null || ++level <= vertical * 2) return;
        level = 0;
        if (++index >= Math.max(1, ring * 8)) {
            index = 0;
            if (++ring > radius) {
                column = null;
                return;
            }
        }
        var offset = PlacementSearch.ringOffset(ring, index);
        column = origin.offset(offset[0], 0, offset[1]);
    }
}
