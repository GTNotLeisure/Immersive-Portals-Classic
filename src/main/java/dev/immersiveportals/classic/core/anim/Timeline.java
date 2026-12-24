// Adapted for Minecraft 1.7.10 from Immersive Portals Reforged. See META-INF/NOTICE.
package dev.immersiveportals.classic.core.anim;

import java.util.ArrayList;
import java.util.List;

public class Timeline implements Motion {

    public enum Playback {
        ONCE,
        LOOP,
        PING_PONG
    }

    public record Key(double tick, PoseDelta pose, Easing easing) {}

    private final List<Key> keys;
    private final Playback playback;
    private final double length;

    private Timeline(List<Key> keys, Playback playback) {
        this.keys = List.copyOf(keys);
        this.playback = playback;
        this.length = keys.get(keys.size() - 1)
            .tick();
    }

    public static Builder builder() {
        return new Builder();
    }

    public List<Key> keys() {
        return keys;
    }

    public Playback playback() {
        return playback;
    }

    public double length() {
        return length;
    }

    @Override
    public PoseDelta sample(double ticks) {
        double t = wrap(ticks);
        if (t <= keys.get(0)
            .tick()) {
            return keys.get(0)
                .pose();
        }
        for (int i = 1; i < keys.size(); i++) {
            Key b = keys.get(i);
            if (t <= b.tick()) {
                Key a = keys.get(i - 1);
                double span = b.tick() - a.tick();
                double k = span <= 0 ? 1.0 : (t - a.tick()) / span;
                return PoseDelta.interpolate(
                    a.pose(),
                    b.pose(),
                    b.easing()
                        .applyClamped(k));
            }
        }
        return keys.get(keys.size() - 1)
            .pose();
    }

    private double wrap(double ticks) {
        if (length <= 0 || ticks <= 0) {
            return Math.max(0, ticks);
        }
        return switch (playback) {
            case ONCE -> Math.min(ticks, length);
            case LOOP -> ticks % length;
            case PING_PONG -> {
                double cycle = ticks % (2 * length);
                yield cycle <= length ? cycle : 2 * length - cycle;
            }
        };
    }

    public static class Builder {

        private final List<Key> keys = new ArrayList<>();
        private Playback playback = Playback.ONCE;

        private Builder() {}

        public Builder key(double tick, PoseDelta pose, Easing easing) {
            if (!keys.isEmpty() && tick <= keys.get(keys.size() - 1)
                .tick()) {
                throw new IllegalArgumentException("keyframe ticks must increase");
            }
            keys.add(new Key(tick, pose, easing));
            return this;
        }

        public Builder then(double duration, PoseDelta pose, Easing easing) {
            double last = keys.isEmpty() ? 0
                : keys.get(keys.size() - 1)
                    .tick();
            return key(last + duration, pose, easing);
        }

        public Builder playback(Playback p) {
            this.playback = p;
            return this;
        }

        public Timeline build() {
            if (keys.isEmpty() || keys.get(0)
                .tick() > 0) {
                keys.add(0, new Key(0, PoseDelta.NONE, Easing.LINEAR));
            }
            return new Timeline(keys, playback);
        }
    }
}
