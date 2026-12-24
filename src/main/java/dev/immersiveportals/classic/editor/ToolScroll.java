package dev.immersiveportals.classic.editor;

public class ToolScroll {

    private static final int NOTCH = 120;
    private int control;
    private int remainder;

    public int steps(int nextControl, int delta) {
        if (delta == 0) return 0;
        if (nextControl != control || Integer.signum(delta) != Integer.signum(remainder)) clear();
        control = nextControl;
        long total = (long) remainder + delta;
        remainder = (int) (total % NOTCH);
        return (int) (total / NOTCH);
    }

    public void clear() {
        remainder = 0;
    }
}
