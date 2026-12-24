package dev.immersiveportals.classic.frameless;

import java.util.Collection;
import java.util.List;
import java.util.function.ObjLongConsumer;

public class DoorWork<T> {

    private static final long NANOS = 1_500_000L;
    private int cursor;

    public void run(Collection<T> pending, ObjLongConsumer<T> action) {
        if (pending.isEmpty()) {
            cursor = 0;
            return;
        }
        var entries = List.copyOf(pending);
        long deadline = System.nanoTime() + NANOS;
        int n = entries.size();
        if (cursor >= n) cursor = 0;
        for (int i = 0; i < n; i++) {
            T entry = entries.get(cursor);
            cursor = (cursor + 1) % n;
            action.accept(entry, deadline);
            if (System.nanoTime() - deadline >= 0) return;
        }
    }
}
