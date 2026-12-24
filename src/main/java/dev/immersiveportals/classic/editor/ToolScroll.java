package dev.immersiveportals.classic.editor;

import dev.immersiveportals.classic.compat.Mods;

public class ToolScroll {

    private static final int LWJGL2_NOTCH = 120;
    private int control;
    private int remainder;

    public int steps(int nextControl, int delta) {
        /*
         * lwjgl3ify already accumulates fractional motion and emits whole notches.
         */
        if (delta == 0 || Mods.Lwjgl3ify.isModLoaded()) return delta;
        if (nextControl != control || Integer.signum(delta) != Integer.signum(remainder)) clear();
        control = nextControl;
        long total = (long) remainder + delta;
        remainder = (int) (total % LWJGL2_NOTCH);
        return (int) (total / LWJGL2_NOTCH);
    }

    public void clear() {
        remainder = 0;
    }
}
