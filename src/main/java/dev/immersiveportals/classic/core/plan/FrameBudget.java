// Adapted for Minecraft 1.7.10 from Immersive Portals Reforged. See META-INF/NOTICE.
package dev.immersiveportals.classic.core.plan;

public class FrameBudget {

    private final int minViews;
    private final int maxViews;
    private double targetMillis;
    private double averageMillis;
    private int views;
    private int calmFrames;

    public FrameBudget(int minViews, int maxViews, double targetMillis) {
        if (minViews < 0 || maxViews < minViews || !(targetMillis > 0)) {
            throw new IllegalArgumentException("invalid budget");
        }
        this.minViews = minViews;
        this.maxViews = maxViews;
        this.targetMillis = targetMillis;
        this.views = maxViews;
    }

    public int views() {
        return views;
    }

    public double averageMillis() {
        return averageMillis;
    }

    public void setTargetMillis(double targetMillis) {
        if (targetMillis > 0) {
            this.targetMillis = targetMillis;
        }
    }

    public void report(double millis, int viewsDrawn) {
        averageMillis = averageMillis == 0 ? millis : averageMillis * 0.85 + millis * 0.15;
        if (millis > targetMillis * 2.0) {
            views = Math.max(minViews, Math.min(views, viewsDrawn) / 2);
            calmFrames = 0;
            return;
        }
        if (averageMillis > targetMillis) {
            views = Math.max(minViews, views - 1);
            calmFrames = 0;
            return;
        }
        if (averageMillis < targetMillis * 0.6 && viewsDrawn >= views) {
            calmFrames++;
            if (calmFrames >= 20) {
                views = Math.min(maxViews, views + 1);
                calmFrames = 0;
            }
        }
    }
}
