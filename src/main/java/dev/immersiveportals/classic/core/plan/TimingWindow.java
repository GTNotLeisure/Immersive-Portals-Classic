package dev.immersiveportals.classic.core.plan;

import java.util.Arrays;

public class TimingWindow {

    public record Summary(int count, long lastNanos, long medianNanos, long p95Nanos, long maxNanos) {}

    private final long[] values = new long[128];
    private int size;
    private int cursor;
    private Summary cached;

    public void add(long nanos) {
        if (nanos < 0) return;
        values[cursor] = nanos;
        cursor = (cursor + 1) % values.length;
        if (size < values.length) size++;
        cached = null;
    }

    public Summary summary() {
        if (cached != null) return cached;
        if (size == 0) return cached = new Summary(0, 0, 0, 0, 0);
        var sorted = Arrays.copyOf(values, size);
        Arrays.sort(sorted);
        long lower = sorted[(size - 1) / 2];
        long median = lower + (sorted[size / 2] - lower) / 2;
        int latest = (cursor + values.length - 1) % values.length;
        return cached = new Summary(size, values[latest], median, sorted[(size * 95 - 1) / 100], sorted[size - 1]);
    }

    public void clear() {
        size = cursor = 0;
        cached = null;
    }
}
